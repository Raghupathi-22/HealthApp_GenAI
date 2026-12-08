# 07 – Java / Spring Boot Backend Guide (`backend-java`)

> Scope: the core REST API of the HealthAI Platform, found in `backend-java/`.
> Stack: **Spring Boot 3.3.5**, **Java 21**, Maven, Spring Web MVC, Spring Security (stateless JWT, jjwt 0.12.6),
> Spring Data JPA / Hibernate 6, Flyway, PostgreSQL 16, springdoc-openapi 2.6.0, Micrometer + Prometheus,
> AWS SDK v2 (S3) and Lombok.
> Everything in this guide is taken from the code in the repository. Items marked **"(not implemented)"** are ideas or
> recommendations only.

---

## Table of contents

1. [What the service does](#1-what-the-service-does)
2. [Project layout and build](#2-project-layout-and-build)
3. [Architecture](#3-architecture)
4. [Request lifecycle through the filter chain](#4-request-lifecycle-through-the-filter-chain)
5. [Package-by-package, class-by-class reference](#5-package-by-package-class-by-class-reference)
6. [REST endpoint catalogue](#6-rest-endpoint-catalogue)
7. [Design patterns used](#7-design-patterns-used)
8. [JWT security in depth](#8-jwt-security-in-depth)
9. [Key flows as sequence diagrams](#9-key-flows-as-sequence-diagrams)
10. [Configuration and profiles](#10-configuration-and-profiles)
11. [OpenAPI / Swagger](#11-openapi--swagger)
12. [Observability](#12-observability)
13. [Testing strategy](#13-testing-strategy)
14. [Docker build](#14-docker-build)
15. [Deployment steps](#15-deployment-steps)
16. [Java 21 and modern Java features used](#16-java-21-and-modern-java-features-used)
17. [Study notes](#17-study-notes)
18. [Interview Q&A](#18-interview-qa)
19. [Practical exercises](#19-practical-exercises)

---

## 1. What the service does

`backend-java` is the **system of record** and the **only public API** of the platform. The React frontend talks
only to this service (`/api/v1/**`). The Java API:

* registers users and logs them in (JWT access token + rotating refresh token),
* stores the patient's profile, medications, dose-intake log, health metrics, appointments and uploaded reports,
* generates 30‑minute doctor slots and books appointments without double-booking,
* computes adherence, trends and dashboard aggregates,
* **delegates all AI work** (chat, document ingestion/RAG indexing, report analysis) to the Python service
  `backend-ai` over HTTP with an internal API key, and **persists** the results,
* writes a security/compliance **audit trail** (`audit_logs`),
* exposes OpenAPI docs, health probes and Prometheus metrics.

```mermaid
flowchart LR
    Browser[React SPA] -- "HTTPS /api/v1 + Bearer JWT" --> API[backend-java :8080]
    API -- "JDBC (HikariCP)" --> PG[(PostgreSQL 16)]
    API -- "local disk or S3" --> Store[(Report files)]
    API -- "HTTP /ai/v1 + X-Internal-Api-Key + X-User-Id" --> AI[backend-ai :8000 FastAPI]
    Prom[Prometheus] -- "/actuator/prometheus" --> API
```

---

## 2. Project layout and build

```
backend-java/
├── pom.xml                      # Boot 3.3.5 parent, Java 21, deps listed below
├── Dockerfile                   # 3-stage build -> eclipse-temurin:21-jre-alpine, non-root
├── mvnw / mvnw.cmd / .mvn/      # Maven wrapper
└── src/
    ├── main/java/com/healthai/platform/
    │   ├── HealthAiApplication.java
    │   ├── audit/        AuditAction, AuditService
    │   ├── client/       AiServiceClient + client/dto (snake_case records)
    │   ├── config/       AppProperties, ApplicationConfig, AsyncConfig, OpenApiConfig, RestClientConfig
    │   ├── controller/   11 @RestControllers
    │   ├── domain/       entity/ (14 JPA entities + BaseEntity), enums/ (12 enums)
    │   ├── dto/          35 Java records (requests/responses)
    │   ├── exception/    ApiException hierarchy + GlobalExceptionHandler
    │   ├── mapper/       7 hand-written entity->DTO mappers
    │   ├── repository/   14 Spring Data JPA repositories
    │   ├── security/     SecurityConfig, JwtService, JwtAuthenticationFilter, ...
    │   ├── service/      interfaces + event/ + impl/
    │   ├── storage/      FileStorageService, LocalFileStorageService, S3FileStorageService
    │   └── util/         TimeRange
    ├── main/resources/
    │   ├── application.yml, application-docker.yml, application-aws.yml
    │   ├── db/migration/V1__init_schema.sql, V2__indexes.sql
    │   └── db/sample-data/V3__sample_data.sql   (demo data; not loaded by the aws profile / prod)
    └── test/
        ├── java/...      8 test classes
        └── resources/application-test.yml   # H2 in PostgreSQL mode
```

### 2.1 Dependencies (from `pom.xml`)

| Dependency | Why it is there |
|---|---|
| `spring-boot-starter-web` | Spring MVC, embedded Tomcat, Jackson, `RestClient` |
| `spring-boot-starter-validation` | Jakarta Bean Validation (`@Valid`, `@NotBlank`, `@Future`, …) |
| `spring-boot-starter-data-jpa` | Hibernate 6 + Spring Data repositories |
| `spring-boot-starter-security` | Filter chain, `AuthenticationManager`, BCrypt, method security |
| `spring-boot-starter-actuator` | `/actuator/health`, probes, metrics |
| `flyway-core` + `flyway-database-postgresql` | Versioned schema migrations (Flyway 10 needs the DB-specific module) |
| `postgresql` (runtime) | JDBC driver |
| `jjwt-api` / `jjwt-impl` / `jjwt-jackson` 0.12.6 | Creating and verifying HS256 JWTs |
| `springdoc-openapi-starter-webmvc-ui` 2.6.0 | `/v3/api-docs` + Swagger UI |
| `micrometer-registry-prometheus` | `/actuator/prometheus` exposition format |
| `software.amazon.awssdk:s3` (BOM 2.28.29) | S3 storage backend (commons-logging excluded – `spring-jcl` bridges it) |
| `lombok` (optional) | `@Getter/@Setter/@RequiredArgsConstructor/@Slf4j` |
| `spring-boot-starter-test`, `spring-security-test`, `h2` (test) | JUnit 5, Mockito, AssertJ, MockMvc, in-memory DB |

Build plugin notes:

* `maven-compiler-plugin` uses `<release>21</release>` and `<parameters>true</parameters>` (keeps method parameter
  names so `@PathVariable UUID id` / `@RequestParam` work without explicit names) and registers Lombok as an
  annotation processor.
* `maven-surefire-plugin` runs tests with `-XX:+EnableDynamicAgentLoading -Xshare:off` to silence the JDK 21 warning
  caused by Mockito's inline mock maker attaching an agent.
* `spring-boot-maven-plugin` excludes Lombok from the fat jar; `finalName` is `healthai-backend` → `target/healthai-backend.jar`.

```bash
./mvnw -B verify                 # compile + all tests (H2, no Docker needed)
./mvnw spring-boot:run           # needs PostgreSQL on localhost:5432 (db/user/pwd = healthai)
```

---

## 3. Architecture

### 3.1 Layered architecture

The code follows a classic **layered** (n-tier) architecture. Each layer depends only on the layers below it and
entities never leave the service layer (controllers only see records from `dto`).

| Layer | Package(s) | Responsibility |
|---|---|---|
| Web / API | `controller`, `exception` | HTTP mapping, bean validation, `@AuthenticationPrincipal`, ProblemDetail errors |
| Security (cross-cutting) | `security` | JWT filter, authentication, authorization, CORS, headers |
| Application / business | `service`, `service.impl`, `service.event`, `audit` | Use cases, transactions, ownership checks, auditing |
| Mapping | `mapper`, `dto` | Entity → record conversion, API contracts |
| Persistence | `repository`, `domain.entity`, `domain.enums` | Spring Data JPA, JPQL, entity mapping |
| Integration | `client`, `client.dto`, `storage` | Python AI service, local/S3 file storage |
| Infrastructure | `config`, `util` | Typed properties, beans (Clock, RestClient, executor, OpenAPI) |

### 3.2 Component diagram

```mermaid
flowchart TB
    subgraph Web["Web layer"]
        AC[AuthController]
        UC[UserController]
        DC[DashboardController]
        RC[ReportController]
        DoC[DoctorController]
        ApC[AppointmentController]
        MC[MedicationController]
        HC[HealthMetricController]
        AnC[AnalyticsController]
        CC[ChatController]
        AdC[AdminController]
        GEH[GlobalExceptionHandler]
    end

    subgraph Sec["Security"]
        SC[SecurityConfig]
        JF[JwtAuthenticationFilter]
        JS[JwtService]
        UDS[CustomUserDetailsService]
        REP[RestAuthenticationEntryPoint]
    end

    subgraph Svc["Service layer"]
        AS[AuthServiceImpl]
        US[UserService]
        DS[DashboardService]
        RS[ReportServiceImpl]
        RIS[ReportIngestionService]
        DoS[DoctorService]
        ApS[AppointmentServiceImpl]
        MS[MedicationServiceImpl]
        HS[HealthMetricService]
        AnS[AnalyticsServiceImpl]
        CS[ChatServiceImpl]
        AuS[AuditService]
    end

    subgraph Int["Integration"]
        AIC[AiServiceClient]
        FSS{{FileStorageService}}
        LFS[LocalFileStorageService]
        S3S[S3FileStorageService]
    end

    subgraph Data["Persistence"]
        Repo[(14 JPA repositories)]
        PG[(PostgreSQL)]
    end

    JF --> JS
    AC --> AS
    UC --> US
    DC --> DS
    RC --> RS
    DoC --> DoS
    DoC --> ApS
    ApC --> ApS
    MC --> MS
    HC --> HS
    AnC --> AnS
    CC --> CS
    AdC --> AuS

    AS --> JS
    AS --> UDS
    RS --> FSS
    RS --> AIC
    RS -. "ReportUploadedEvent (after commit, @Async)" .-> RIS
    RIS --> FSS
    RIS --> AIC
    CS --> AIC
    DS --> MS
    AnS --> MS
    FSS --- LFS
    FSS --- S3S

    AS & US & RS & ApS & MS --> AuS
    Svc --> Repo --> PG
    AIC -->|HTTP| PY[backend-ai]
```

### 3.3 Cross-cutting rules visible in the code

* **Ownership by construction** – every user-scoped repository query includes the user id
  (`findByIdAndUserId`, `findByUserIdOrderBy…`). A resource that belongs to someone else yields **404**, not 403,
  so existence is not leaked.
* **Identity from the token** – controllers never accept a `userId` from the client; they read
  `@AuthenticationPrincipal UserPrincipal me` and pass `me.id()` down.
* **No entity leaks** – controllers return records from `dto`, built by `mapper` classes; `UserMapper` never
  exposes `passwordHash`.
* **`open-in-view: false`** – lazy associations must be fetched inside the service transaction (repositories use
  `join fetch` where the mapper needs `doctor.user`).
* **Slow I/O outside DB transactions** – AI calls in `ChatServiceImpl.sendMessage`, `ReportServiceImpl.analyze` and
  `ReportIngestionService.ingest` are wrapped by short `TransactionTemplate` blocks, so no JDBC connection is held while
  waiting up to 60 s for the AI service.
* **Deterministic time** – a single `Clock` bean (`Clock.systemUTC()`) is injected everywhere; tests pass
  `Clock.fixed(...)`.

---

## 4. Request lifecycle through the filter chain

```mermaid
flowchart TD
    A[HTTP request] --> B[Tomcat connector]
    B --> C["Servlet filters (Boot): CharacterEncoding, FormContent, RequestContext, metrics"]
    C --> D["DelegatingFilterProxy → FilterChainProxy (Spring Security)"]
    D --> E["CorsFilter (uses corsConfigurationSource)"]
    E --> F["HeaderWriterFilter (CSP, HSTS, X-Frame-Options: DENY, nosniff, Referrer-Policy)"]
    F --> G["JwtAuthenticationFilter (added before UsernamePasswordAuthenticationFilter)"]
    G -->|valid Bearer| G1["SecurityContext ← UsernamePasswordAuthenticationToken(UserPrincipal)<br/>MDC userId"]
    G -->|invalid Bearer| G2["request attr healthai.jwt.error = reason"]
    G1 --> H[ExceptionTranslationFilter]
    G2 --> H
    H --> I["AuthorizationFilter: OPTIONS & PUBLIC_PATHS permitAll, /api/v1/admin/** hasRole ADMIN, others authenticated"]
    I -->|denied, anonymous| J1["RestAuthenticationEntryPoint.commence → 401 ProblemDetail + WWW-Authenticate: Bearer"]
    I -->|denied, authenticated| J2["RestAuthenticationEntryPoint.handle → 403 ProblemDetail"]
    I -->|allowed| K[DispatcherServlet]
    K --> L["HandlerMapping → @RestController method"]
    L --> M["Argument resolution: @Valid @RequestBody, @RequestParam, @AuthenticationPrincipal"]
    M --> N["Method security proxy (@PreAuthorize on AdminController)"]
    N --> O["Service (@Transactional proxy) → Repository → PostgreSQL"]
    O --> P["Mapper → record DTO → Jackson JSON"]
    L -. any exception .-> Q["GlobalExceptionHandler → RFC 7807 ProblemDetail"]
```

Important details:

1. **The JWT filter runs only inside the security chain.** `SecurityConfig.jwtFilterRegistration` creates a
   `FilterRegistrationBean` with `setEnabled(false)`. Without it Spring Boot would auto-register the `@Component`
   filter a second time in the servlet container chain.
2. **The filter never rejects requests itself.** An invalid token simply leaves the context anonymous and stores the
   reason in the request attribute `healthai.jwt.error`. Public endpoints therefore still work with a stale token,
   and protected endpoints are rejected by the entry point with a precise `detail` (e.g. "Token is invalid or expired").
3. **No database hit per request.** The principal is rebuilt purely from verified claims
   (`UserPrincipal.fromClaims(id, email, role)`).
4. **MDC** – the filter puts `userId` in the SLF4J MDC and removes it in `finally`; the log pattern prints
   `%X{userId:-}`.
5. **Errors in two places** – security-layer errors (before the DispatcherServlet) are written by
   `RestAuthenticationEntryPoint`; everything after the DispatcherServlet goes through `GlobalExceptionHandler`. Both
   produce the same ProblemDetail shape.

---

## 5. Package-by-package, class-by-class reference

### 5.1 Root

| Class | Responsibility |
|---|---|
| `HealthAiApplication` | `@SpringBootApplication` + `@ConfigurationPropertiesScan` (binds the `AppProperties` record). `main` calls `SpringApplication.run`. |

### 5.2 `config`

| Class | Responsibility | Key members / collaborators |
|---|---|---|
| `AppProperties` | Immutable, typed configuration bound from `app.*` via `@ConfigurationProperties(prefix="app")`. Nested records: `Jwt(secret, accessTtlMinutes=15, refreshTtlDays=7)`, `Ai(serviceUrl, internalApiKey, connectTimeout=5s, readTimeout=60s)`, `Storage(type=local, localDir, s3Bucket, awsRegion, maxFileSizeBytes=10485760)`, `Cors(allowedOrigins)`, plus `clinicTimezone` (default `UTC`). Defaults use `@DefaultValue`. | Injected into `JwtService`, `SecurityConfig`, `RestClientConfig`, storage services, `ReportServiceImpl`, `AppointmentServiceImpl`. |
| `ApplicationConfig` | Declares the `Clock` bean (`Clock.systemUTC()`) and a Jackson `Module` (`lenient-instant`) whose `LenientInstantDeserializer` accepts `2025-01-31T10:00:00Z`, `2025-01-31T10:00:00+05:30` **and** `2025-01-31T10:00:00` (assumed UTC). Invalid strings go to `ctxt.handleWeirdStringValue` → 400. | Used whenever an `Instant` is deserialized (appointments, intakes, metrics). |
| `AsyncConfig` | `@EnableAsync`; implements `AsyncConfigurer`. Bean `taskExecutor` = `ThreadPoolTaskExecutor` (core 2, max 8, queue 100, prefix `healthai-async-`, waits up to 30 s on shutdown). Uncaught async exceptions are logged. | Runs `ReportIngestionService.onReportUploaded`. |
| `OpenApiConfig` | Builds the `OpenAPI` bean: title "HealthAI Platform API", version `v1`, and a global HTTP bearer security scheme named `bearerAuth` (`BEARER_SCHEME`). | Controllers that are public (`AuthController`) override it with an empty `@SecurityRequirements`. |
| `RestClientConfig` | Bean `aiRestClient`: `RestClient` with base URL `app.ai.service-url`, JDK `HttpClient` forced to **HTTP/1.1** (uvicorn does not support h2c upgrade), connect timeout, `JdkClientHttpRequestFactory` read timeout and a default `X-Internal-Api-Key` header. Also a `RestClientCustomizer` adding `User-Agent: healthai-backend-java` to every builder. | Injected into `AiServiceClient` via `@Qualifier("aiRestClient")`. |

### 5.3 `security`

| Class | Responsibility | Key members |
|---|---|---|
| `SecurityConfig` | `@EnableWebSecurity` + `@EnableMethodSecurity`. Builds the `SecurityFilterChain`: CSRF off, CORS on, **stateless** sessions, form login/basic/logout disabled, URL rules, ProblemDetail entry point & access-denied handler, hardened headers, JWT filter before `UsernamePasswordAuthenticationFilter`. | `PUBLIC_PATHS` array; beans `passwordEncoder()` (`BCryptPasswordEncoder(10)`), `jwtFilterRegistration` (disabled servlet registration), `authenticationManager` (`ProviderManager` + `DaoAuthenticationProvider`), `corsConfigurationSource()`. |
| `JwtService` | Issues and verifies HS256 JWTs. Validates the secret length (≥ 32 bytes after Base64 decoding) at startup. | `generateAccessToken`, `generateRefreshToken`, `parseAccessToken` → `UserPrincipal`, `parseRefreshToken` → `Claims`, `getAccessTtlSeconds`, `getRefreshTtl`; private `buildToken`, `parse(token, expectedType)`. Constants `CLAIM_EMAIL/ROLE/TYPE`, `TYPE_ACCESS/REFRESH`, issuer `healthai-platform`. |
| `JwtAuthenticationFilter` | `OncePerRequestFilter`. Reads `Authorization: Bearer …`, verifies via `JwtService`, sets the `SecurityContext`, sets MDC `userId`; on `InvalidTokenException` records the reason in `TOKEN_ERROR_ATTRIBUTE`. | `doFilterInternal`. |
| `CustomUserDetailsService` | `UserDetailsService` used only by login: trims + lower-cases the email, `findByEmailIgnoreCase`, maps to `UserPrincipal.from(user)` or throws `UsernameNotFoundException`. | `@Transactional(readOnly = true)`. |
| `UserPrincipal` | **Record** implementing `UserDetails`: `(id, email, role, passwordHash, enabled)`. Authority `ROLE_<role>`. `from(User)` (login, includes hash) and `fromClaims(...)` (JWT, hash `null`, enabled `true`). `isAdmin()`. `toString()` overridden so the hash is never logged. | Injected into controllers via `@AuthenticationPrincipal`. |
| `RestAuthenticationEntryPoint` | Implements both `AuthenticationEntryPoint` (401) and `AccessDeniedHandler` (403). Writes `application/problem+json` using the Spring `ObjectMapper`; 401 also sets `WWW-Authenticate: Bearer` and uses the JWT error reason as `detail` if present. | `commence`, `handle`, private `write`. |

### 5.4 `domain.entity`

All entities extend `BaseEntity` and use Lombok `@Getter @Setter @NoArgsConstructor`.

| Entity | Table | Notable mapping |
|---|---|---|
| `BaseEntity` (`@MappedSuperclass`) | – | `@Id @GeneratedValue(strategy = UUID) UUID id`; `@CreationTimestamp createdAt` (not updatable); `@UpdateTimestamp updatedAt`. `equals` uses `Hibernate.getClass` + id (proxy-safe); `hashCode` is class-based (stable before/after persist). |
| `User` | `users` | `email` unique, `passwordHash`, `fullName`, `@Enumerated(STRING) Role role`, `phone`, `LocalDate dateOfBirth`, `gender`, `enabled` (default true), `Instant lastLoginAt`. |
| `RefreshToken` | `refresh_tokens` | `@ManyToOne(LAZY) user`, `tokenHash` (64 hex chars, unique), `expiresAt`, `revoked`, `revokedAt`; method `isActive(now)`. |
| `PatientProfile` | `patient_profiles` | `@OneToOne(LAZY) user` (unique), `bloodGroup`, `BigDecimal heightCm`, `allergies`, `chronicConditions`, `emergencyContact`. Created empty on registration. |
| `Doctor` | `doctors` | `@OneToOne(LAZY) user`, `specialty`, `qualification`, `yearsExperience`, `BigDecimal consultationFee`, `BigDecimal rating`, `bio`, `@OneToMany(mappedBy="doctor", cascade=ALL, orphanRemoval=true) availability`. |
| `DoctorAvailability` | `doctor_availability` | `@ManyToOne(LAZY) doctor`, `Integer dayOfWeek` (1=Mon…7=Sun, ISO), `LocalTime startTime/endTime`. |
| `Appointment` | `appointments` | `@ManyToOne(LAZY) patient (User)`, `@ManyToOne(LAZY) doctor`, `Instant startTime/endTime`, `AppointmentStatus status` (default SCHEDULED), `AppointmentType type` (default IN_PERSON), `reason`, `notes`. |
| `MedicalReport` | `medical_reports` | `user`, `title`, `ReportType reportType`, `fileName`, `contentType`, `Long fileSize`, `storageKey`, `ReportStatus status` (default UPLOADED), `LocalDate reportDate`, `Instant uploadedAt`, `errorMessage`. |
| `ReportAnalysis` | `report_analyses` | `@OneToOne(LAZY) report` (unique), `summary`, and three **JSONB** columns via `@JdbcTypeCode(SqlTypes.JSON)`: `List<String> findings`, `List<Map<String,Object>> abnormalValues`, `List<String> recommendations`; `RiskLevel riskLevel` (default LOW). |
| `Medication` | `medications` | `user`, `name`, `dosage`, `MedicationFrequency frequency`, JSONB `List<String> timesOfDay`, `startDate`, `endDate`, `instructions`, `prescribedBy`, `active`. |
| `MedicationIntake` | `medication_intakes` | `@ManyToOne medication`, `@ManyToOne user` (denormalised owner for fast adherence queries), `scheduledAt`, `takenAt`, `IntakeStatus status`. |
| `HealthMetric` | `health_metrics` | `user`, `MetricType metricType`, `Double value`, `Double secondaryValue`, `unit`, `recordedAt`, `notes`. |
| `ChatSession` | `chat_sessions` | `user`, `title`. |
| `ChatMessage` | `chat_messages` | `@ManyToOne session`, `ChatRole role`, `content`, `agent`, JSONB `List<Map<String,Object>> sources`. |
| `AuditLog` | `audit_logs` | `UUID userId` (plain column, **no** association – audit rows must outlive users), `action`, `entityType`, `entityId`, JSONB `Map<String,Object> details`, `ipAddress`, `userAgent`. |

### 5.5 `domain.enums`

| Enum | Values | Notes |
|---|---|---|
| `Role` | PATIENT, DOCTOR, ADMIN | JWT `role` claim; authority `ROLE_<name>` |
| `AppointmentStatus` | SCHEDULED, COMPLETED, CANCELLED, NO_SHOW | Only SCHEDULED blocks a slot |
| `AppointmentType` | IN_PERSON, VIDEO | default IN_PERSON |
| `ChatRole` | USER, ASSISTANT | lower-cased when sent to Python history |
| `IntakeStatus` | TAKEN, MISSED, SKIPPED | adherence = TAKEN / all |
| `MedicationFrequency` | ONCE_DAILY, TWICE_DAILY, THRICE_DAILY, WEEKLY, AS_NEEDED | informational |
| `MetricStatus` | NORMAL, WARNING, CRITICAL | ordinal order is used to pick "worse" status |
| `MetricType` | HEART_RATE, BLOOD_PRESSURE, BLOOD_GLUCOSE, WEIGHT, SLEEP_HOURS, STEPS, SPO2, TEMPERATURE | **Enum with behaviour**: each constant carries `defaultUnit`, normal band and warning band; `evaluate(Double)` returns NORMAL/WARNING/CRITICAL. |
| `ReportStatus` | UPLOADED, PROCESSING, INDEXED, FAILED | ingestion state machine |
| `ReportType` | LAB, IMAGING, PRESCRIPTION, DISCHARGE, OTHER | default OTHER |
| `RiskLevel` | LOW, MEDIUM, HIGH | unknown AI value → MEDIUM |
| `Trend` | UP, DOWN, STABLE | ±3 % threshold |

`MetricType` reference bands (normal / warning; outside warning = CRITICAL):

| Type | Unit | Normal | Warning |
|---|---|---|---|
| HEART_RATE | bpm | 60–100 | 45–120 |
| BLOOD_PRESSURE (systolic) | mmHg | 90–129 | 80–159 |
| BLOOD_GLUCOSE | mg/dL | 70–140 | 54–200 |
| WEIGHT | kg | always normal | – |
| SLEEP_HOURS | hours | 7–9 | 5–11 |
| STEPS | steps | ≥ 5000 | ≥ 2000 |
| SPO2 | % | 95–100 | 90–100 |
| TEMPERATURE | °C | 36.1–37.5 | 35.0–38.9 |

Diastolic is evaluated separately in `AnalyticsServiceImpl.evaluate` (normal 60–84, warning 50–99) and the worse
of systolic/diastolic wins.

### 5.6 `repository`

All interfaces extend `JpaRepository<Entity, UUID>`.

| Repository | Custom methods | Technique |
|---|---|---|
| `UserRepository` | `findByEmailIgnoreCase`, `existsByEmailIgnoreCase` | derived queries |
| `RefreshTokenRepository` | `findByTokenHash`; `@Modifying revokeAllForUser(userId, now)`; `@Modifying deleteExpired(cutoff)` | JPQL bulk update/delete (`deleteExpired` is declared but not called anywhere yet) |
| `PatientProfileRepository` | `findByUserId` | derived |
| `DoctorRepository` | `findAllWithUser()`, `findBySpecialtyWithUser(specialty)` (case-insensitive), `findByUserId` | JPQL `join fetch d.user` to avoid N+1 |
| `DoctorAvailabilityRepository` | `findByDoctorIdAndDayOfWeekOrderByStartTime` | derived |
| `AppointmentRepository` | `findForPatient`, `findForDoctor` (optional status via `:status is null or …`), `findByIdWithDoctor`, `findActiveForDoctorBetween`, `findActiveForPatientBetween` (half-open overlap `startTime < :to and endTime > :from`, SCHEDULED only), `countByPatientIdAndStatusAndStartTimeAfter`, `findUpcomingForPatient`, `findByPatientIdAndStartTimeGreaterThanEqual` | JPQL + `join fetch` + derived |
| `MedicalReportRepository` | `findByUserIdOrderByUploadedAtDesc`, `findTop5ByUserIdOrderByUploadedAtDesc`, `findByIdAndUserId`, `countByUserId` | derived, `Top5` limit |
| `ReportAnalysisRepository` | `findByReportId`, `deleteByReportId` | derived |
| `MedicationRepository` | `findByUserIdOrderByCreatedAtDesc`, `findByUserIdAndActiveOrderByCreatedAtDesc`, `findByIdAndUserId`, `countByUserIdAndActiveTrue` | derived |
| `MedicationIntakeRepository` | `findByMedicationIdAndScheduledAtBetweenOrderByScheduledAtDesc`, `findByUserIdAndScheduledAtBetween`, `deleteByMedicationId` | derived |
| `HealthMetricRepository` | `search(userId, type?, from, to)`, `findByUserIdAndMetricTypeAndRecordedAtBetweenOrderByRecordedAtAsc`, `findLatestPerType(userId)` (correlated `max(recordedAt)` subquery) | JPQL + derived |
| `ChatSessionRepository` | `findByUserIdOrderByUpdatedAtDesc`, `findByIdAndUserId` | derived |
| `ChatMessageRepository` | `findBySessionIdOrderByCreatedAtAsc`, `findTop20BySessionIdOrderByCreatedAtDesc`, `countBySessionId`, `deleteBySessionId` | derived |
| `AuditLogRepository` | `findByUserId`, `findByAction`, `findByUserIdAndAction` (all `Pageable`) | separate derived queries because PostgreSQL cannot infer the type of a `null` UUID parameter in `:p is null` |

### 5.7 `dto`

All DTOs are **Java records**. Request records carry Bean Validation annotations; response records are plain.

| Group | Records |
|---|---|
| Auth | `RegisterRequest(fullName 2–150, email, password 8–100 + letter&digit pattern)`, `LoginRequest`, `RefreshTokenRequest`, `AuthResponse(accessToken, refreshToken, tokenType, expiresIn, user)` with factory `AuthResponse.bearer(...)`, `UserDto`, `UpdateProfileRequest(fullName, phone pattern, @Past dateOfBirth, gender)` |
| Dashboard / paging | `DashboardSummaryDto`, `PageResponse<T>(content, page, size, totalElements, totalPages)` with generic factory `of(Page<E>, Function<E,T>)` |
| Reports | `MedicalReportDto`, `ReportAnalysisDto`, `AbnormalValueDto` |
| Doctors / appointments | `DoctorDto`, `SlotDto`, `AppointmentDto`, `CreateAppointmentRequest(@NotNull doctorId, @NotNull @Future startTime, reason ≤ 500, type)`, `RescheduleAppointmentRequest(@NotNull @Future startTime)` |
| Medications | `MedicationDto`, `MedicationRequest(name, dosage, frequency, timesOfDay ≤ 6 items each `HH:mm`, dates, instructions, prescribedBy, active)`, `IntakeDto`, `IntakeRequest(@NotNull scheduledAt, takenAt, @NotNull status)`, `AdherenceDto`, `DailyAdherenceDto` |
| Metrics / analytics | `HealthMetricDto`, `HealthMetricRequest(@NotNull metricType, @NotNull @PositiveOrZero value ≤ 1e6, secondaryValue ≤ 1000, unit ≤ 20, @PastOrPresent recordedAt, notes)`, `TrendDto`, `TrendPointDto`, `AnalyticsOverviewDto`, `MetricSummaryDto`, `MonthCountDto` |
| Chat | `ChatSessionDto`, `ChatMessageDto`, `SourceDto`, `CreateChatSessionRequest(title ≤ 200)`, `SendMessageRequest(@NotBlank content ≤ 4000)` |
| Admin | `AuditLogDto` |

### 5.8 `mapper`

Hand-written `@Component` mappers (no MapStruct). Each exposes `toDto(...)`.

| Mapper | Converts | Detail |
|---|---|---|
| `UserMapper` | `User → UserDto` | never copies `passwordHash` |
| `DoctorMapper` | `Doctor → DoctorDto` | `fullName` comes from `doctor.getUser()` (needs fetched user) |
| `AppointmentMapper` | `Appointment → AppointmentDto` | denormalises doctor name + specialty |
| `HealthMetricMapper` | `HealthMetric → HealthMetricDto` | 1:1 |
| `MedicationMapper` | `Medication → MedicationDto`, `MedicationIntake → IntakeDto` | null `timesOfDay` → `List.of()` |
| `ReportMapper` | `MedicalReport → MedicalReportDto`, `ReportAnalysis → ReportAnalysisDto` | converts JSONB maps to `AbnormalValueDto` |
| `ChatMapper` | `ChatSession → ChatSessionDto`, `ChatMessage → ChatMessageDto` | converts JSONB maps to `SourceDto` using pattern matching (`instanceof Number n`) |

### 5.9 `service` (interfaces), `service.event`, `service.impl`

Six services have an interface + `Impl` (`AuthService`, `AppointmentService`, `MedicationService`, `ReportService`,
`ChatService`, `AnalyticsService`); simpler read-mostly services are concrete classes
(`UserService`, `DashboardService`, `DoctorService`, `HealthMetricService`, `ReportIngestionService`).

#### `AuthServiceImpl`
* **Collaborators:** `UserRepository`, `PatientProfileRepository`, `RefreshTokenRepository`, `PasswordEncoder`,
  `AuthenticationManager`, `JwtService`, `UserMapper`, `AuditService`, `Clock`.
* `register` – normalises the email (trim + lower-case), 409 if it exists, BCrypt-hashes the password, saves a
  `PATIENT`, creates an empty `PatientProfile`, audits `USER_REGISTERED`, returns tokens.
* `login` – delegates to `AuthenticationManager.authenticate` (DAO provider + BCrypt). On failure audits
  `LOGIN_FAILED` (email + exception class) and rethrows; on success sets `lastLoginAt`, audits `LOGIN_SUCCESS`.
* `refresh` – `@Transactional(noRollbackFor = InvalidTokenException.class)`; see [§8.4](#84-refresh-token-rotation-and-reuse-detection).
* `logout` – revokes the stored token if present (idempotent) and audits `LOGOUT`; unknown tokens are ignored (still 204).
* `issueTokens` – creates access + refresh JWT, stores **SHA-256 hex** of the refresh token with expiry.
* `hash` (package-private static) – `MessageDigest SHA-256` + `HexFormat`.

#### `UserService`
`getCurrentUser(userId)`, `updateCurrentUser(userId, UpdateProfileRequest)` (blank → null for phone/gender, audits
`PROFILE_UPDATED`).

#### `DashboardService`
`summary(userId)` – read-only transaction that combines: upcoming SCHEDULED count, next appointment
(`findUpcomingForPatient` first element), active medication count, report count, 30‑day adherence (via
`MedicationService`), latest metric per type (de-duplicated with a `Set` in case two readings share the same
timestamp) and top‑5 recent reports.

#### `DoctorService`
`list(specialty?)` (uses fetch-join queries) and `get(id)` (404 if missing).

#### `AppointmentServiceImpl`
* Constants/fields: `SLOT_LENGTH = 30 min`, `ZoneId zone = app.clinic-timezone`.
* `getSlots(doctorId, date)` – 404 for unknown doctor; loads availability windows for ISO day-of-week; loads
  SCHEDULED appointments overlapping the local day; generates 30‑minute slots inside every window;
  `available = start > now && no overlap`; sorted by start.
* `list(principal, status?)` – **role aware**: a `DOCTOR` sees appointments of the `Doctor` row linked to their
  user; everybody else sees their own bookings.
* `book` – doctor must exist; doctors cannot book themselves; `validateSlot` (future, aligned to :00/:30 in the
  clinic zone, inside an availability window); `ensureNoConflicts` (doctor busy → 409 "already booked", patient busy
  → 409 "another appointment"); save; audits `APPOINTMENT_BOOKED` with doctorId + startTime.
* `cancel` / `reschedule` – `findAccessible` allows the patient, the doctor or an ADMIN (others → 404); only
  SCHEDULED can change (409 otherwise); reschedule excludes the appointment itself from conflict checks and audits
  `from`/`to`.
* `saveAndFlush` wrapper – converts `DataIntegrityViolationException` (partial unique index
  `uk_appointments_doctor_slot_active`) into a 409, closing the race between check and insert.

#### `MedicationServiceImpl`
* CRUD scoped by `findByIdAndUserId`; `apply` normalises the request (trim, distinct + sorted `timesOfDay`,
  `startDate` defaults to existing or today, `endDate ≥ startDate` else 400, `active` defaults true). Audits
  create/update/delete. Delete removes intakes first.
* `recordIntake` – TAKEN without `takenAt` → `clock.instant()`; MISSED/SKIPPED force `takenAt = null`
  (matches the DB CHECK `status <> 'TAKEN' OR taken_at IS NOT NULL`).
* `listIntakes` – ownership check then range query.
* `adherence(userId, days)` – clamps 1..365, builds the UTC window *[today-(days-1) 00:00, today 23:59:59.999999999]*,
  calls the pure static `calculateAdherence` which returns totals, overall rate (one decimal) and a per-day series
  where days without logs have `rate = null`.

#### `HealthMetricService`
`list(userId, type?, TimeRange)`; `create` – BLOOD_PRESSURE requires `secondaryValue` (400), unit defaults to
`MetricType.getDefaultUnit()`, `recordedAt` defaults to now.

#### `AnalyticsServiceImpl`
* `trends(userId, type, days)` – window starts at UTC midnight `days-1` days ago; `buildTrend` groups readings per
  UTC day into a `TreeMap`, averages value and secondary value, computes avg/min/max over raw readings (2 decimals) and
  `computeTrend` (first-half mean vs second-half mean, ±3 % → UP/DOWN, else STABLE).
* `overview(userId)` – latest reading per type, 7‑day average per type, status via `evaluate`, 30‑day adherence,
  and `appointmentsByMonth` for the last 6 months (cancelled excluded, empty months filled with 0).

#### `ReportServiceImpl`
* `upload` – validation chain: non-empty → size ≤ `maxFileSizeBytes` → content-type normalised
  (`image/jpg`, `image/pjpeg` → `image/jpeg`) and in `ALLOWED_TYPES` → **magic-byte check** (`%PDF`, PNG 8-byte
  signature, JPEG `FF D8 FF`) → `sanitizeFileName` (strip path, whitelist `[A-Za-z0-9._-]`, max 120 chars) → key
  `reports/<userId>/<random-uuid>-<fileName>` → `storage.store` → `saveAndFlush` (on failure delete the stored file:
  compensating action) → `publishEvent(new ReportUploadedEvent(id))` → audit `REPORT_UPLOADED` → DTO with status
  `UPLOADED`.
* `list`, `get` – owner scoped.
* `delete` – deletes analysis, report row, stored file (best effort) and AI vectors (best effort); audits.
* `analyze` – **not** `@Transactional`; reads report in a short tx; 409 if `PROCESSING`; if not `INDEXED` runs
  `ingestionService.ingest` synchronously (409 if it still fails); calls AI (503 on failure); upserts the single
  `ReportAnalysis` row in a second short tx; maps `riskLevel` leniently; audits `REPORT_ANALYZED`.
* `getAnalysis` – 404 "No analysis exists yet" when absent.

#### `ReportIngestionService`
* `onReportUploaded(ReportUploadedEvent)` – annotated `@Async` **and**
  `@TransactionalEventListener(phase = AFTER_COMMIT)`: runs on the `healthai-async-*` pool only if the upload
  transaction committed (never for a rolled-back upload).
* `ingest(reportId)` – tx1 sets `PROCESSING`; loads bytes from storage; calls `AiServiceClient.ingestDocument`
  outside any tx; tx2 sets `INDEXED` or `FAILED` with `errorMessage`. Returns the final status (used by `analyze`).

#### `ChatServiceImpl`
* `createSession` (title default "New conversation", max 200), `listSessions` (by `updatedAt desc`),
  `deleteSession` (messages first, then session), `getMessages` (ownership check, oldest first).
* `sendMessage` – **three phases**: tx1 (ownership, load last 20 messages and reverse to chronological, auto-title from
  the first message (≤ 60 chars + "…"), bump `updatedAt`, save USER message, return history) → AI call (no tx) → tx2
  (save ASSISTANT message with `withDisclaimer(reply, disclaimer)` appended only once, `agent`, `sources` as JSONB maps).

#### `ReportUploadedEvent` (`service.event`)
`record ReportUploadedEvent(UUID reportId)` – a domain event carrying only the id (the listener reloads fresh state).

### 5.10 `client` and `client.dto`

`AiServiceClient` (`@Component`) wraps the `aiRestClient`. Every call adds `X-User-Id`; the internal key is a
default header.

| Method | Python endpoint | Failure behaviour (**fallback strategy**) |
|---|---|---|
| `chat(userId, sessionId, message, history)` | `POST /ai/v1/chat` (JSON) | Never throws: returns `AiChatResponse(FALLBACK_REPLY, "fallback", "unknown", [], DISCLAIMER)`; an empty/null reply is treated as a failure too |
| `ingestDocument(userId, documentId, title, fileName, contentType, bytes)` | `POST /ai/v1/documents/ingest` (multipart: `file`, `user_id`, `document_id`, `title`) | Returns `Optional.empty()` → report marked `FAILED` |
| `deleteDocument(userId, documentId)` | `DELETE /ai/v1/documents/{id}?user_id=` | Logged only (best effort) |
| `analyzeDocument(userId, documentId)` | `POST /ai/v1/documents/{id}/analyze` `{user_id}` | Throws `AiServiceUnavailableException` → **503** ProblemDetail |

A private `NamedByteArrayResource` overrides `getFilename()` so the byte array is sent as a proper file part.

Wire records (all `@JsonNaming(SnakeCaseStrategy)` so Java camelCase ↔ Python snake_case):
`AiChatRequest`, `AiChatResponse`, `AiHistoryMessage`, `AiSource`, `AiIngestResponse`, `AiAnalyzeRequest`,
`AiAnalyzeResponse`, `AiAbnormalValue`.

### 5.11 `storage`

| Class | Activation | Behaviour |
|---|---|---|
| `FileStorageService` | interface | `store(key, bytes, contentType)`, `load(key)`, `delete(key)` |
| `LocalFileStorageService` | `@ConditionalOnProperty(app.storage.type=local, matchIfMissing=true)` | Root = `STORAGE_LOCAL_DIR` (created at startup). Writes to a temp file then `ATOMIC_MOVE`. `resolve(key)` normalises and rejects keys escaping the root (**path-traversal guard**). |
| `S3FileStorageService` | `@ConditionalOnProperty(app.storage.type=s3)` | Builds `S3Client` for `AWS_REGION` using the default credentials chain (IRSA on EKS). `putObject` sets no explicit `serverSideEncryption`, so objects inherit the bucket's default **SSE-KMS** (Terraform CMK). Fails fast if `S3_BUCKET` is blank. Implements `DisposableBean` to close the client. A package-private constructor accepts an `S3Client` for testing. |

### 5.12 `audit`

* `AuditAction` – enum of 16 actions (USER_REGISTERED, LOGIN_SUCCESS, LOGIN_FAILED, TOKEN_REFRESHED,
  TOKEN_REUSE_DETECTED, LOGOUT, PROFILE_UPDATED, REPORT_UPLOADED/DELETED/ANALYZED,
  APPOINTMENT_BOOKED/CANCELLED/RESCHEDULED, MEDICATION_CREATED/UPDATED/DELETED).
* `AuditService`
  * `log(userId, action, entityType, entityId, details?)` – builds an `AuditLog`, enriches it with client IP
    (first `X-Forwarded-For` entry or `remoteAddr`, ≤ 45 chars) and User-Agent (≤ 500 chars) from
    `RequestContextHolder`, and saves it inside a `TransactionTemplate` with **`PROPAGATION_REQUIRES_NEW`**, so audit
    rows survive a rollback of the business transaction (e.g. failed login). All exceptions are swallowed and logged.
  * `search(userId?, action?, page, size)` – page clamped ≥ 0, size 1..100, sorted by `createdAt desc`; returns
    `PageResponse<AuditLogDto>`.

### 5.13 `exception`

```mermaid
classDiagram
    RuntimeException <|-- ApiException
    ApiException <|-- BadRequestException : 400 Bad Request
    ApiException <|-- InvalidFileException : 400 Invalid File
    ApiException <|-- InvalidTokenException : 401 Invalid Token
    ApiException <|-- ResourceNotFoundException : 404 Resource Not Found
    ApiException <|-- ConflictException : 409 Conflict
    ApiException <|-- FileStorageException : 500 File Storage Error
    ApiException <|-- AiServiceUnavailableException : 503 AI Service Unavailable
    class ApiException {
      -HttpStatus status
      -String title
      +getStatus()
      +getTitle()
    }
```

`GlobalExceptionHandler` (`@RestControllerAdvice`, extends `ResponseEntityExceptionHandler`):

| Exception | Status | Title / detail |
|---|---|---|
| `ApiException` subclasses | from the exception | its title + message (5xx are logged with stack trace) |
| `BadCredentialsException`, `DisabledException` | 401 | "Authentication Failed" – "Invalid email or password" / "Account is disabled" |
| other `AuthenticationException` | 401 | "Unauthorized" |
| `AccessDeniedException` (e.g. `@PreAuthorize`) | 403 | "Forbidden" |
| `MethodArgumentNotValidException` (`@Valid` body) | 400 | "Validation Failed" + `errors{field: message}` |
| `HandlerMethodValidationException` (`@Min/@Max` on params) | 400 | "Validation Failed" + `errors{param: message}` |
| `ConstraintViolationException` | 400 | "Validation Failed" + `errors` |
| `DataIntegrityViolationException` | 409 | "The request conflicts with existing data" |
| anything else | 500 | generic message, no internals |

`type` is `https://api.healthai.com/problems/<slug-of-title>`; `instance` is the request URI (also enforced for the
framework's own ProblemDetails via the overridden `createResponseEntity`).

Example:

```json
{
  "type": "https://api.healthai.com/problems/validation-failed",
  "title": "Validation Failed",
  "status": 400,
  "detail": "Request body is invalid",
  "instance": "/api/v1/auth/register",
  "errors": { "email": "must be a well-formed email address", "password": "size must be between 8 and 100" }
}
```

### 5.14 `util`

`TimeRange(Instant from, Instant to)` record with `parse(from, to, defaultDays, clock)`:
* `to` missing → now; `from` missing → `to - defaultDays`;
* each boundary may be `yyyy-MM-dd` (from = 00:00 UTC, to = 23:59:59.999999999 UTC), an ISO instant, an offset
  date-time or a local date-time (UTC);
* `from > to` → `BadRequestException`.
Used by `HealthMetricController.list` and `MedicationController.intakes`.

---

## 6. REST endpoint catalogue

Base path `/api/v1`, JSON in camelCase, errors as ProblemDetail. "Auth" = requires `Authorization: Bearer <access>`.

### 6.1 `AuthController` – `/api/v1/auth` (public, `@SecurityRequirements` removes the lock icon in Swagger)

| Method | Path | Body | Success | Errors |
|---|---|---|---|---|
| POST | `/auth/register` | `RegisterRequest` | **201** `AuthResponse` | 400 validation, 409 duplicate email |
| POST | `/auth/login` | `LoginRequest` | 200 `AuthResponse` | 400, 401 invalid credentials / disabled |
| POST | `/auth/refresh` | `RefreshTokenRequest` | 200 `AuthResponse` (new pair) | 401 invalid/expired/revoked/reused |
| POST | `/auth/logout` | `RefreshTokenRequest` | **204** | 400 |

### 6.2 `UserController` – `/api/v1/users` (Auth)

| Method | Path | Body | Response |
|---|---|---|---|
| GET | `/users/me` | – | `UserDto` |
| PUT | `/users/me` | `UpdateProfileRequest` | `UserDto` |

### 6.3 `DashboardController` – `/api/v1/dashboard` (Auth)

| Method | Path | Response |
|---|---|---|
| GET | `/dashboard/summary` | `DashboardSummaryDto` |

### 6.4 `ReportController` – `/api/v1/reports` (Auth, owner scoped)

| Method | Path | Input | Response | Notes |
|---|---|---|---|---|
| POST | `/reports` | multipart `file` (required), `title?`, `reportType?` (default OTHER), `reportDate?` (`yyyy-MM-dd`) | **201** `MedicalReportDto` (status UPLOADED) | 400 invalid file; multipart limit 10 MB file / 11 MB request |
| GET | `/reports` | – | `MedicalReportDto[]` newest first | |
| GET | `/reports/{id}` | – | `MedicalReportDto` | 404 if not owner |
| DELETE | `/reports/{id}` | – | **204** | removes analysis, file, vectors |
| POST | `/reports/{id}/analyze` | – | `ReportAnalysisDto` | 409 still processing / cannot index, 503 AI down |
| GET | `/reports/{id}/analysis` | – | `ReportAnalysisDto` | 404 if none yet |

### 6.5 `DoctorController` – `/api/v1/doctors` (Auth)

| Method | Path | Params | Response |
|---|---|---|---|
| GET | `/doctors` | `specialty?` (case-insensitive) | `DoctorDto[]` sorted by name |
| GET | `/doctors/{id}` | – | `DoctorDto` |
| GET | `/doctors/{id}/slots` | `date` (ISO date, required) | `SlotDto[]` (30‑min, `available` flag) |

### 6.6 `AppointmentController` – `/api/v1/appointments` (Auth)

| Method | Path | Body / params | Response | Errors |
|---|---|---|---|---|
| GET | `/appointments` | `status?` | `AppointmentDto[]` (patient: own; doctor: their schedule) | |
| POST | `/appointments` | `CreateAppointmentRequest` | **201** `AppointmentDto` | 400 not future/misaligned/outside hours, 404 doctor, 409 conflict |
| PATCH | `/appointments/{id}/cancel` | – | `AppointmentDto` | 404 not accessible, 409 not SCHEDULED |
| PATCH | `/appointments/{id}/reschedule` | `RescheduleAppointmentRequest` | `AppointmentDto` | 400/404/409 |

### 6.7 `MedicationController` – `/api/v1/medications` (Auth)

| Method | Path | Body / params | Response |
|---|---|---|---|
| GET | `/medications` | `active?` | `MedicationDto[]` |
| POST | `/medications` | `MedicationRequest` | **201** `MedicationDto` |
| PUT | `/medications/{id}` | `MedicationRequest` | `MedicationDto` |
| DELETE | `/medications/{id}` | – | **204** |
| POST | `/medications/{id}/intakes` | `IntakeRequest` | **201** `IntakeDto` |
| GET | `/medications/{id}/intakes` | `from?`, `to?` (date or date-time; default last 30 days) | `IntakeDto[]` |
| GET | `/medications/adherence` | `days` (1–365, default 30) | `AdherenceDto` |

### 6.8 `HealthMetricController` – `/api/v1/health-metrics` (Auth)

| Method | Path | Body / params | Response |
|---|---|---|---|
| GET | `/health-metrics` | `type?`, `from?`, `to?` (default last 30 days) | `HealthMetricDto[]` newest first |
| POST | `/health-metrics` | `HealthMetricRequest` | **201** `HealthMetricDto` |

### 6.9 `AnalyticsController` – `/api/v1/analytics` (Auth)

| Method | Path | Params | Response |
|---|---|---|---|
| GET | `/analytics/trends` | `type` (required), `days` (1–365, default 30) | `TrendDto` |
| GET | `/analytics/overview` | – | `AnalyticsOverviewDto` |

### 6.10 `ChatController` – `/api/v1/chat/sessions` (Auth)

| Method | Path | Body | Response |
|---|---|---|---|
| POST | `/chat/sessions` | `CreateChatSessionRequest` (optional body) | **201** `ChatSessionDto` |
| GET | `/chat/sessions` | – | `ChatSessionDto[]` (most recent first) |
| DELETE | `/chat/sessions/{id}` | – | **204** |
| GET | `/chat/sessions/{id}/messages` | – | `ChatMessageDto[]` (oldest first) |
| POST | `/chat/sessions/{id}/messages` | `SendMessageRequest` | 200 `ChatMessageDto` (assistant reply) |

### 6.11 `AdminController` – `/api/v1/admin` (ADMIN only)

| Method | Path | Params | Response |
|---|---|---|---|
| GET | `/admin/audit-logs` | `userId?`, `action?`, `page=0`, `size=20` (max 100) | `PageResponse<AuditLogDto>` |

### 6.12 Infrastructure endpoints

| Path | Access | Purpose |
|---|---|---|
| `/actuator/health`, `/actuator/health/liveness`, `/actuator/health/readiness` | public | probes (details hidden) |
| `/actuator/prometheus` | public | Prometheus scrape |
| `/actuator/info`, `/actuator/metrics` | exposed but **authenticated** (not in `PUBLIC_PATHS`) | ad-hoc inspection |
| `/v3/api-docs`, `/swagger-ui.html` | public | OpenAPI + UI |

Total: **37 business endpoints** in 11 controllers.

---

## 7. Design patterns used

| Pattern | Where | Why it matters |
|---|---|---|
| **Layered architecture** | controller → service → repository | Separation of concerns; each layer testable in isolation |
| **Repository** | `repository/*` (Spring Data generates implementations) | Persistence abstraction; derived queries + JPQL |
| **DTO (as records)** | `dto/*`, `client/dto/*` | Stable API contract, immutability, no lazy-loading leaks |
| **Mapper** | `mapper/*` | Single place to convert entity → DTO; keeps `passwordHash` private |
| **Service interface + implementation** | `AuthService`/`AuthServiceImpl`, … | Programming to interfaces; collaborators are easy to mock (e.g. `MedicationService` is a mock in `AnalyticsServiceTest`) |
| **Strategy** | `FileStorageService` with `LocalFileStorageService` / `S3FileStorageService`, selected by `@ConditionalOnProperty(app.storage.type)` | Swap storage without touching `ReportServiceImpl` |
| **Template method / callback templates** | `TransactionTemplate.execute(...)`, `RestClient` fluent API, `OncePerRequestFilter.doFilterInternal`, `ResponseEntityExceptionHandler` overrides | Framework owns the algorithm, code supplies the variable step |
| **Builder** | `Jwts.builder()`, `RestClient.builder()`, `HttpClient.newBuilder()`, `S3Client.builder()`, `PutObjectRequest.builder()`, `new OpenAPI().info(...)` | Readable construction of complex immutable objects |
| **Static factory** | `AuthResponse.bearer`, `PageResponse.of`, `UserPrincipal.from/fromClaims`, `ResourceNotFoundException.of` | Intention-revealing creation |
| **Observer / event-driven (after-commit)** | `ApplicationEventPublisher.publishEvent(ReportUploadedEvent)` + `@TransactionalEventListener(AFTER_COMMIT)` + `@Async` | Decouples upload from slow AI ingestion; never ingests an uncommitted row |
| **Global exception handler (Controller advice)** | `GlobalExceptionHandler`, `RestAuthenticationEntryPoint` | One consistent RFC 7807 error contract |
| **Fallback / graceful degradation** | `AiServiceClient.chat` fallback reply, `ingestDocument` → `Optional.empty`, best-effort `deleteDocument` | Platform stays usable when the AI service is down |
| **Chain of responsibility** | Spring Security filter chain incl. `JwtAuthenticationFilter` | Each filter handles one concern |
| **Proxy / AOP** | `@Transactional`, `@Async`, `@PreAuthorize` | Cross-cutting concerns without boilerplate |
| **Compensating action** | `ReportServiceImpl.upload` deletes stored file if the DB insert fails | Poor-man's saga across file store + DB |
| **Enum with behaviour** | `MetricType.evaluate` | Domain rules live next to the data |
| **Dependency injection via constructor** | everywhere (`@RequiredArgsConstructor` or explicit constructors) | Immutability, testability (`new XServiceImpl(mocks…)` in tests) |

---

## 8. JWT security in depth

### 8.1 Token format

| Claim | Access token | Refresh token |
|---|---|---|
| `jti` | random UUID | random UUID (guarantees uniqueness → unique hash) |
| `iss` | `healthai-platform` | `healthai-platform` |
| `sub` | user id (UUID) | user id |
| `email` | user email | user email |
| `role` | `PATIENT`/`DOCTOR`/`ADMIN` | same |
| `type` | `access` | `refresh` |
| `iat` / `exp` | now / now + 15 min (`JWT_ACCESS_TTL_MINUTES`) | now / now + 7 days (`JWT_REFRESH_TTL_DAYS`) |
| Algorithm | HS256 with `Keys.hmacShaKeyFor(base64Decode(JWT_SECRET))` | same key |

```java
// JwtService.buildToken (abridged)
return Jwts.builder()
        .id(jti).issuer(ISSUER).subject(userId.toString())
        .claim(CLAIM_EMAIL, email).claim(CLAIM_ROLE, role.name()).claim(CLAIM_TYPE, type)
        .issuedAt(Date.from(now)).expiration(Date.from(now.plus(ttl)))
        .signWith(key, Jwts.SIG.HS256)
        .compact();
```

### 8.2 Validation

```java
Claims claims = Jwts.parser()
        .verifyWith(key)                       // signature (HMAC-SHA256)
        .requireIssuer(ISSUER)                 // iss must match
        .clock(() -> Date.from(clock.instant())) // injectable clock => testable expiry
        .build()
        .parseSignedClaims(token)              // rejects unsigned / alg=none tokens
        .getPayload();
if (!expectedType.equals(claims.get(CLAIM_TYPE, String.class))) throw new InvalidTokenException(...);
if (claims.getSubject() == null || claims.get(CLAIM_ROLE, String.class) == null) throw new InvalidTokenException(...);
```

Every `JwtException | IllegalArgumentException` becomes `InvalidTokenException("Token is invalid or expired")`.
The **type check** stops a long-lived refresh token from being used as an access token (and vice versa).
The constructor fails fast when the key is shorter than 256 bits.

### 8.3 Passwords – BCrypt

* `BCryptPasswordEncoder(10)` (cost factor 10 = 2¹⁰ rounds, salt embedded in the `$2a$10$…` string).
* Login uses `DaoAuthenticationProvider` → `CustomUserDetailsService` → `UserPrincipal.from(user)`; the provider
  compares with `passwordEncoder.matches` and throws `BadCredentialsException` (unknown email is hidden as bad
  credentials) or `DisabledException` when `enabled = false`.
* Registration enforces 8–100 chars with at least one letter and one digit.

### 8.4 Refresh-token rotation and reuse detection

* Refresh tokens are JWTs, but the DB stores only `SHA-256(token)` in `refresh_tokens.token_hash` – a DB leak does
  not reveal usable tokens.
* `refresh(token)`:
  1. verify signature/expiry/type (`parseRefreshToken`),
  2. look up by hash → unknown → 401,
  3. **already revoked → reuse detected**: revoke *all* active tokens of the user (bulk JPQL), audit
     `TOKEN_REUSE_DETECTED`, 401. The method is `@Transactional(noRollbackFor = InvalidTokenException.class)` so the
     mass revocation is committed even though an exception is thrown,
  4. expired → 401; disabled user → 401,
  5. revoke the presented token (`revoked=true, revokedAt=now`), audit `TOKEN_REFRESHED`, issue and store a new pair.
* `logout(token)` revokes the stored token (idempotent, always 204).
* Access tokens are **not** revocable (stateless) – their short 15‑minute TTL limits exposure.

### 8.5 Filter, context and authorization

* `JwtAuthenticationFilter` – see §4. Only processes a header that starts with `Bearer ` when the context is empty.
* URL authorization (`SecurityConfig`):
  * `OPTIONS /**` → permitAll (CORS pre-flight),
  * `PUBLIC_PATHS` → permitAll: `/api/v1/auth/**`, Swagger (`/swagger-ui.html`, `/swagger-ui/**`, `/v3/api-docs/**`),
    `/actuator/health/**`, `/actuator/prometheus`, `/error`,
  * `/api/v1/admin/**` → `hasRole('ADMIN')`,
  * everything else → `authenticated()`.
* **Method security** – `@EnableMethodSecurity` + `@PreAuthorize("hasRole('ADMIN')")` on `AdminController`
  (defence in depth: URL rule *and* method rule).
* **Ownership checks** – in the service layer: `findByIdAndUserId` for reports, medications, chat sessions;
  `AppointmentServiceImpl.findAccessible` allows patient, linked doctor or admin. Not-owned ⇒ 404.

### 8.6 CORS

From `CORS_ALLOWED_ORIGINS` (comma separated, trimmed). Methods GET/POST/PUT/PATCH/DELETE/OPTIONS; headers
`Authorization, Content-Type, Accept, X-Requested-With, X-Request-Id`; exposed `Location, X-Request-Id`;
`allowCredentials=true`; pre-flight cache 1 h. Exact origins only (no wildcard – required when credentials are allowed).

### 8.7 Security headers

| Header | Value |
|---|---|
| `X-Content-Type-Options` | `nosniff` |
| `X-Frame-Options` | `DENY` (asserted in `AuthControllerTest`) |
| `Strict-Transport-Security` | `max-age=31536000; includeSubDomains` (only sent over HTTPS) |
| `Referrer-Policy` | `strict-origin-when-cross-origin` |
| `Content-Security-Policy` | `default-src 'self'; img-src 'self' data:; style-src 'self' 'unsafe-inline'; script-src 'self'; frame-ancestors 'none'; object-src 'none'` |

Plus: CSRF disabled (no cookies – bearer tokens are not sent automatically by browsers), stateless sessions,
`server.error.include-message/stacktrace: never`.

### 8.8 Service-to-service auth (Java → Python)

`X-Internal-Api-Key: <INTERNAL_API_KEY>` (default header on the RestClient) and `X-User-Id: <uuid>` on every
call; the user id is also in the body/query so Python can scope its FAISS metadata filter.

---

## 9. Key flows as sequence diagrams

### 9.1 Login

```mermaid
sequenceDiagram
    autonumber
    participant B as Browser
    participant F as Security chain
    participant AC as AuthController
    participant AS as AuthServiceImpl
    participant AM as AuthenticationManager (DAO)
    participant UDS as CustomUserDetailsService
    participant DB as PostgreSQL
    participant JS as JwtService
    participant AU as AuditService
    B->>F: POST /api/v1/auth/login {email,password}
    F->>AC: permitAll (PUBLIC_PATHS)
    AC->>AS: login(@Valid LoginRequest)
    AS->>AM: authenticate(email.lower(), password)
    AM->>UDS: loadUserByUsername(email)
    UDS->>DB: select * from users where upper(email)=upper(?)
    AM->>AM: BCrypt.matches(password, hash), enabled?
    alt bad credentials
        AS->>AU: log(LOGIN_FAILED) [REQUIRES_NEW]
        AS-->>B: 401 ProblemDetail "Invalid email or password"
    else ok
        AS->>DB: update users.last_login_at
        AS->>AU: log(LOGIN_SUCCESS)
        AS->>JS: generateAccessToken / generateRefreshToken
        AS->>DB: insert refresh_tokens(token_hash=SHA-256, expires_at)
        AS-->>B: 200 {accessToken, refreshToken, tokenType:"Bearer", expiresIn:900, user}
    end
```

### 9.2 Authenticated request

```mermaid
sequenceDiagram
    autonumber
    participant B as Browser
    participant JF as JwtAuthenticationFilter
    participant JS as JwtService
    participant AZ as AuthorizationFilter
    participant C as MedicationController
    participant S as MedicationServiceImpl
    participant DB as PostgreSQL
    B->>JF: GET /api/v1/medications (Authorization: Bearer eyJ...)
    JF->>JS: parseAccessToken(token)
    alt valid
        JS-->>JF: UserPrincipal(id,email,role)
        JF->>JF: SecurityContext.setAuthentication, MDC.userId
    else invalid/expired
        JF->>JF: request.setAttribute(healthai.jwt.error, reason)
    end
    JF->>AZ: chain.doFilter
    alt anonymous on protected path
        AZ-->>B: 401 ProblemDetail + WWW-Authenticate: Bearer
    else authenticated
        AZ->>C: list(@AuthenticationPrincipal me, active)
        C->>S: list(me.id(), active)
        S->>DB: select ... where user_id = ? order by created_at desc
        S-->>C: List<MedicationDto>
        C-->>B: 200 JSON
    end
```

### 9.3 Refresh with rotation and reuse detection

```mermaid
sequenceDiagram
    autonumber
    participant B as Browser
    participant AS as AuthServiceImpl
    participant JS as JwtService
    participant DB as refresh_tokens
    participant AU as AuditService
    B->>AS: POST /auth/refresh {refreshToken: R1}
    AS->>JS: parseRefreshToken(R1) (signature, exp, type=refresh)
    AS->>DB: findByTokenHash(sha256(R1))
    alt not found
        AS-->>B: 401 "Refresh token is not recognised"
    else revoked (reuse!)
        AS->>DB: update set revoked=true where user_id=? and revoked=false
        AS->>AU: TOKEN_REUSE_DETECTED
        Note over AS: noRollbackFor=InvalidTokenException keeps the revocation
        AS-->>B: 401 "Refresh token has been revoked"
    else active
        AS->>DB: R1.revoked=true, revoked_at=now
        AS->>AU: TOKEN_REFRESHED
        AS->>JS: new access A2 + refresh R2
        AS->>DB: insert sha256(R2)
        AS-->>B: 200 {A2, R2}
    end
```

### 9.4 Report upload and asynchronous ingestion

```mermaid
sequenceDiagram
    autonumber
    participant B as Browser
    participant RC as ReportController
    participant RS as ReportServiceImpl (@Transactional)
    participant FS as FileStorageService
    participant DB as PostgreSQL
    participant EV as ApplicationEventPublisher
    participant RIS as ReportIngestionService (@Async, AFTER_COMMIT)
    participant AI as AiServiceClient → backend-ai
    B->>RC: POST /reports (multipart file,title,reportType,reportDate)
    RC->>RS: upload(me.id(), file, ...)
    RS->>RS: size, MIME, magic bytes, sanitize file name
    RS->>FS: store("reports/<userId>/<uuid>-<name>", bytes)
    RS->>DB: insert medical_reports(status=UPLOADED)
    RS->>EV: publishEvent(ReportUploadedEvent(id))
    RS->>DB: audit REPORT_UPLOADED (REQUIRES_NEW)
    RS-->>B: 201 MedicalReportDto(status=UPLOADED)
    Note over RS,DB: transaction commits
    EV-->>RIS: onReportUploaded (thread healthai-async-N)
    RIS->>DB: tx1: status=PROCESSING
    RIS->>FS: load(storageKey)
    RIS->>AI: POST /ai/v1/documents/ingest (multipart, X-Internal-Api-Key, X-User-Id)
    alt success
        RIS->>DB: tx2: status=INDEXED
    else error / AI down
        RIS->>DB: tx2: status=FAILED, error_message
    end
    B->>RC: GET /reports/{id} (polling) → INDEXED
    B->>RC: POST /reports/{id}/analyze
    RC->>RS: analyze (no outer tx) → AI analyze → upsert report_analyses
```

### 9.5 Chat delegation

```mermaid
sequenceDiagram
    autonumber
    participant B as Browser
    participant CS as ChatServiceImpl
    participant DB as PostgreSQL
    participant AIC as AiServiceClient
    participant PY as backend-ai (LangGraph)
    B->>CS: POST /chat/sessions/{id}/messages {content}
    CS->>DB: tx1: findByIdAndUserId (404 if foreign)
    CS->>DB: tx1: last 20 messages, auto-title, insert USER message
    CS->>AIC: chat(userId, sessionId, text, history) [no DB tx held]
    AIC->>PY: POST /ai/v1/chat {user_id, session_id, message, history}
    alt AI OK
        PY-->>AIC: {reply, agent, intent, sources, disclaimer}
    else timeout / 5xx / connection refused
        AIC-->>CS: fallback reply, agent="fallback"
    end
    CS->>DB: tx2: insert ASSISTANT message (reply + disclaimer, agent, sources jsonb)
    CS-->>B: 200 ChatMessageDto
```

---

## 10. Configuration and profiles

### 10.1 `application.yml` highlights

| Key | Value | Meaning |
|---|---|---|
| `spring.datasource.*` | `DB_URL`, `DB_USERNAME`, `DB_PASSWORD` | Hikari pool `healthai-pool`, max `DB_POOL_SIZE` (10), min idle 2, 10 s connect timeout |
| `spring.jpa.open-in-view` | `false` | no lazy loading in the view layer |
| `spring.jpa.hibernate.ddl-auto` | `${JPA_DDL_AUTO:none}` | Flyway owns the schema; `validate` optional |
| `hibernate.jdbc.time_zone` | `UTC` | `Instant` ↔ `timestamptz` in UTC |
| `spring.flyway.*` | enabled, `locations: ${FLYWAY_LOCATIONS:classpath:db/migration,classpath:db/sample-data}`, `baseline-on-migrate: false` | migrations at startup; demo data comes from the separate `db/sample-data` location |
| `spring.servlet.multipart` | 10 MB file / 11 MB request | upload limit (service re-checks 10 MiB) |
| `spring.jackson` | `default-property-inclusion: always`, ISO dates, UTC | nulls included in JSON (contract stability) |
| `spring.mvc.problemdetails.enabled` | `true` | framework errors as RFC 7807 |
| `spring.threads.virtual.enabled` | `false` | virtual threads explicitly **off** |
| `server.shutdown` | `graceful` | drains in-flight requests |
| `server.forward-headers-strategy` | `framework` (`native` in `aws`) | honours `X-Forwarded-*` behind ALB/nginx |
| `server.compression.enabled` | `true` | gzip responses |
| `server.error.include-message/stacktrace` | `never` | no information leakage |
| `app.*` | see `AppProperties` | JWT, AI, storage, CORS, clinic timezone |

### 10.2 Environment variables

| Variable | Default | Purpose |
|---|---|---|
| `DB_URL` / `DB_USERNAME` / `DB_PASSWORD` | `jdbc:postgresql://localhost:5432/healthai` / `healthai` / `healthai` | database |
| `DB_POOL_SIZE` | 10 (20 in `aws`) | Hikari max pool |
| `JWT_SECRET` | dev-only 512-bit base64 key | **override outside dev** |
| `JWT_ACCESS_TTL_MINUTES` / `JWT_REFRESH_TTL_DAYS` | 15 / 7 | token lifetimes |
| `AI_SERVICE_URL` / `INTERNAL_API_KEY` | `http://localhost:8000` / `dev-internal-key` | AI service |
| `AI_CONNECT_TIMEOUT` / `AI_READ_TIMEOUT` | 5s / 60s | RestClient timeouts |
| `STORAGE_TYPE` | `local` (`s3` in `aws`) | storage strategy |
| `STORAGE_LOCAL_DIR` | `/tmp/healthai-uploads` (`/data/uploads` in `docker` profile & Dockerfile) | local storage root |
| `S3_BUCKET` / `AWS_REGION` | – / `us-east-1` | S3 storage |
| `CORS_ALLOWED_ORIGINS` | `http://localhost:3000,http://localhost:5173` | browser origins |
| `CLINIC_TIMEZONE` | `UTC` | zone for availability windows & slot alignment |
| `JPA_DDL_AUTO` | `none` | set `validate` to check mappings |
| `FLYWAY_LOCATIONS` | `classpath:db/migration,classpath:db/sample-data` (`classpath:db/migration` in `aws`) | Flyway locations; prod overlay pins schema-only |
| `LOG_LEVEL` | `INFO` | `com.healthai` log level |
| `SERVER_PORT` | 8080 | HTTP port |

### 10.3 Profiles

| Profile | File | What changes |
|---|---|---|
| default | `application.yml` | local development against `localhost` |
| `docker` | `application-docker.yml` | DB host `postgres`, AI URL `http://backend-ai:8000`, uploads in `/data/uploads` (docker-compose service names) |
| `aws` | `application-aws.yml` | Hikari max 20, `STORAGE_TYPE` defaults to `s3`, `forward-headers-strategy: native`, `spring.flyway.locations` defaults to `classpath:db/migration` (**no demo data**). Active in prod, where the overlay sets `SPRING_PROFILES_ACTIVE=docker,aws`. Secrets (`DB_PASSWORD`, `JWT_SECRET`, `INTERNAL_API_KEY`, `DB_URL`) arrive as env vars from AWS Secrets Manager through the **External Secrets Operator**. The file documents an alternative (`SPRING_CONFIG_IMPORT=optional:aws-secretsmanager:healthai/backend` after adding Spring Cloud AWS) – that dependency is **not** in the pom. |
| `test` | `src/test/resources/application-test.yml` | H2 `MODE=PostgreSQL`, Flyway disabled, `ddl-auto=create-drop`, test JWT secret, AI URL `http://localhost:59999` (unreachable on purpose), 1 s/2 s timeouts |

---

## 11. OpenAPI / Swagger

* springdoc scans controllers; `@Tag` groups endpoints (Authentication, Users, Dashboard, Medical Reports,
  Doctors, Appointments, Medications, Health Metrics, Analytics, AI Chat, Admin); `@Operation(summary=…)` documents
  each method; `@Schema(example = "Password@123")` on `RegisterRequest.password`.
* `OpenApiConfig` registers the global `bearerAuth` scheme; `AuthController` opts out with `@SecurityRequirements`.
* `springdoc.swagger-ui.operations-sorter: method`, `tags-sorter: alpha`, `default-produces-media-type: application/json`.
* URLs: `http://localhost:8080/swagger-ui.html` and `http://localhost:8080/v3/api-docs`.
* How to try it: call `POST /api/v1/auth/login` with `demo@healthai.com` / `Password@123`, click **Authorize**, paste
  the `accessToken` (without the `Bearer ` prefix).

---

## 12. Observability

| Concern | Implementation |
|---|---|
| Health | Actuator `health` with `probes.enabled: true` → `/actuator/health/liveness` and `/readiness`; `show-details: never` |
| Metrics | Micrometer; `/actuator/prometheus`; common tag `application=healthai-backend`; `percentiles-histogram` for `http.server.requests` (enables `histogram_quantile` for p95/p99 latency); JVM, Hikari, Tomcat, executor metrics come from Boot auto-configuration |
| Logs | Pattern `%5p [healthai-backend,<traceId>,<userId>]`; `userId` comes from the JWT filter's MDC; `traceId` is only filled if a tracing bridge is added (none is on the classpath today) |
| Audit | `audit_logs` table + `GET /api/v1/admin/audit-logs` |
| Kubernetes | Pod annotations `prometheus.io/scrape|path|port`; startup/liveness/readiness probes on the actuator endpoints |
| Docker | `HEALTHCHECK` on `/actuator/health/liveness` |

Useful PromQL:

```promql
# p95 latency per endpoint
histogram_quantile(0.95, sum by (le, uri) (rate(http_server_requests_seconds_bucket{application="healthai-backend"}[5m])))
# 5xx error ratio
sum(rate(http_server_requests_seconds_count{status=~"5.."}[5m])) / sum(rate(http_server_requests_seconds_count[5m]))
# connection pool saturation
hikaricp_connections_active{pool="healthai-pool"} / hikaricp_connections_max{pool="healthai-pool"}
```

---

## 13. Testing strategy

Test pyramid: many fast **unit tests** with Mockito and fixed clocks, one **web slice** test, one **full-context**
integration test on H2, plus an **HTTP contract** test for the AI client. No Docker/Testcontainers required.

| Test class | Type | What it proves |
|---|---|---|
| `security/JwtServiceTest` (6 tests) | pure unit, `Clock.fixed` | access token round-trip carries `sub/email/role` and `ROLE_PATIENT` authority, TTL 900 s; refresh tokens have `type=refresh`, unique `jti`, 7‑day expiry; wrong token type rejected both ways; token expired after 16 min; forged signature / garbage rejected; short secret fails fast |
| `service/AuthServiceTest` (8) | Mockito | duplicate email (case-insensitive, trimmed) → 409; registration lower-cases email, sets PATIENT, BCrypt hash, creates profile, stores a 64‑char hash ≠ raw token; failed login audited with null user and no token saved; successful login sets `lastLoginAt`; refresh revokes the old token and saves a new one; reuse of a revoked token calls `revokeAllForUser`; unknown token → 401; logout revokes and audits |
| `service/AppointmentServiceTest` (10) | Mockito, fixed Monday 10:05 UTC | 16 slots for a 09–17 window, past and booked slots unavailable; empty list on days without availability; unknown doctor → 404; booking yields 30‑min appointment with doctor name and type; doctor conflict and patient conflict → 409; misaligned / past / out-of-hours → 400; reschedule ignores itself; cannot cancel foreign appointment (404, state unchanged); only SCHEDULED can be cancelled |
| `service/impl/MedicationServiceTest` (5) | Mockito + static pure function | adherence 4/6 = 66.7 % with daily series `[null, 50, 100, 50]`; no data → 0 and null rate; window query covers whole days incl. today; TAKEN without timestamp defaults to now; foreign medication → 404 |
| `service/impl/AnalyticsServiceTest` (5) | pure functions + Mockito | `computeTrend` UP/DOWN/STABLE and edge cases; `buildTrend` daily averages, stats and unit; empty trend uses default unit; query window starts at the right midnight; BP status takes the worse of systolic/diastolic, SPO2 93 → WARNING |
| `client/AiServiceClientTest` (4) | `MockRestServiceServer` bound to a `RestClient.Builder` | snake_case request body (`user_id`, `session_id`, `history[0].role`), `X-Internal-Api-Key` + `X-User-Id` headers, response mapping; chat fallback on 500; analyze maps `abnormal_values.reference_range` and throws `AiServiceUnavailableException` on 500; ingest returns empty on failure |
| `controller/AuthControllerTest` (6) | `@WebMvcTest` + real `SecurityConfig`, entry point and filter imported; `AuthService`, `JwtService`, `CustomUserDetailsService` are `@MockBean` | login returns the token pair and `X-Frame-Options: DENY`; bad credentials → 401 `application/problem+json` with `instance`; register validation returns `errors.email/password/fullName`; register 201; duplicate → 409 "Conflict"; logout 204 and service called |
| `HealthAiApplicationTests` (4) | `@SpringBootTest` + `@AutoConfigureMockMvc`, profile `test` | public endpoints reachable (health, prometheus, api-docs with `bearerAuth`), protected endpoints 401 without/with garbage token; **full patient journey**: register → me → login with upper-case email → refresh rotation (second use 401) → medication with sorted `timesOfDay` → intake → adherence 100 % → BP metric with default unit → trends/overview (6 months) → PDF upload accepted, fake PDF rejected → chat falls back (`agent=fallback`) and both messages persisted → dashboard counts → admin endpoint 403 for patient; appointment conflicts across two patients, 404 for foreign cancel, reschedule and cancel; admin can page audit logs |

Techniques worth noting: constructor injection makes services instantiable with `new` in tests; static
package-private pure functions (`calculateAdherence`, `buildTrend`, `computeTrend`, `evaluate`,
`signatureMatches`) are tested without Spring; `Clock.fixed` removes flakiness; `@MockitoSettings(LENIENT)` in
`AppointmentServiceTest` allows a shared stub set-up.

Limitations (honest): H2 + `create-drop` does **not** execute the Flyway SQL, JSONB, partial indexes or CHECK
constraints of PostgreSQL. A Testcontainers-based test would close that gap (see exercises).

---

## 14. Docker build

```dockerfile
# Abridged view of backend-java/Dockerfile (see the file for exact syntax)
FROM maven:3.9-eclipse-temurin-21 AS build          # 1) build
COPY pom.xml . ; RUN mvn dependency:go-offline      #    dependency layer cached (BuildKit cache mount /root/.m2)
COPY src ./src ; RUN mvn package -DskipTests

FROM eclipse-temurin:21-jre-alpine AS layers        # 2) explode jar into layers
RUN java -Djarmode=tools -jar application.jar extract --layers --launcher --destination extracted

FROM eclipse-temurin:21-jre-alpine                  # 3) runtime
RUN addgroup/adduser 10001 ; mkdir /data/uploads
COPY dependencies/ spring-boot-loader/ snapshot-dependencies/ application/   # least → most volatile
ENV JAVA_OPTS="-XX:+UseContainerSupport -XX:MaxRAMPercentage=75.0 -XX:InitialRAMPercentage=50.0 \
               -XX:+ExitOnOutOfMemoryError -XX:+UseG1GC ..." STORAGE_LOCAL_DIR=/data/uploads SERVER_PORT=8080
USER 10001:10001 ; EXPOSE 8080 ; VOLUME /data/uploads
HEALTHCHECK CMD wget -qO- http://localhost:8080/actuator/health/liveness | grep -q '"UP"'
ENTRYPOINT ["sh","-c","exec java $JAVA_OPTS org.springframework.boot.loader.launch.JarLauncher"]
```

Why: small JRE-only Alpine image, **layered jar** so code changes only rebuild the thin `application/` layer,
non-root UID 10001, container-aware heap, fail-fast on OOM (let the orchestrator restart), `exec` so Java is PID 1
and receives SIGTERM for graceful shutdown. `.dockerignore` excludes `target/`, IDE files, `.git`, `.env*`.

```bash
docker build -t healthai-backend-java backend-java
docker run -p 8080:8080 -e SPRING_PROFILES_ACTIVE=docker \
  -e DB_URL=jdbc:postgresql://postgres:5432/healthai healthai-backend-java
```

---

## 15. Deployment steps

### 15.1 Local (docker-compose)

1. `cp .env.example .env` and adjust secrets.
2. `docker compose up -d --build` – compose builds `./backend-java`, sets `SPRING_PROFILES_ACTIVE=docker`, DB/JWT/AI
   variables, and publishes `8080`.
3. Flyway runs V1–V2 (`db/migration`) and the V3 demo data (`db/sample-data`) at startup; log in with
   `demo@healthai.com` / `Password@123`.
4. Verify: `curl localhost:8080/actuator/health`, open `http://localhost:8080/swagger-ui.html`.

### 15.2 AWS (EKS + RDS + S3)

1. Provision infrastructure with Terraform (`deploy/terraform`: VPC, EKS, RDS PostgreSQL 16, S3, ECR, Secrets
   Manager, IAM/IRSA, CloudWatch).
2. CI builds and pushes the image to ECR (`.github/workflows`).
3. External Secrets Operator syncs `healthai-secrets` (`DB_USERNAME`, `DB_PASSWORD`, `JWT_SECRET`,
   `INTERNAL_API_KEY`) from Secrets Manager; non-secret config comes from the `healthai-config` ConfigMap
   (`SPRING_PROFILES_ACTIVE=docker,aws` and `FLYWAY_LOCATIONS=classpath:db/migration` in prod, `DB_URL`, `S3_BUCKET`, …).
4. `kubectl apply -k deploy/k8s/overlays/<env>` deploys `backend-java` (2 replicas, rolling update `maxUnavailable: 0`,
   service account `backend-java` for IRSA → S3, non-root, read-only root FS with an `emptyDir` on `/tmp`, requests
   250m/512Mi, limits 1 CPU/1Gi).
5. The startup probe allows up to 3 minutes (36 × 5 s) for Flyway + JVM warm-up; readiness gates traffic; `preStop`
   sleeps 10 s so the ALB deregisters the pod before graceful shutdown (`terminationGracePeriodSeconds: 45`).
6. Smoke test: `GET /actuator/health/readiness`, login, `GET /api/v1/dashboard/summary` (prod has no demo users —
   use a registered test account there).

---

## 16. Java 21 and modern Java features used

| Feature (version) | Example in the code |
|---|---|
| **Records** (16) | All DTOs, `UserPrincipal` (record implementing `UserDetails`), `AppProperties` with nested records, `TimeRange`, `ReportUploadedEvent`, generic `PageResponse<T>` |
| **Pattern matching for `instanceof`** (16) | `map.get("page") instanceof Number n ? n.intValue() : null` (`ChatMapper`); `RequestContextHolder.getRequestAttributes() instanceof ServletRequestAttributes attrs` (`AuditService`); `body instanceof ProblemDetail pd && … request instanceof ServletWebRequest swr` (`GlobalExceptionHandler`) |
| **Switch expressions** (14) | `ReportServiceImpl.signatureMatches` – `return switch (contentType) { case "application/pdf" -> …; default -> false; };` |
| **Text blocks** (15) | JSON fixtures in `AiServiceClientTest` |
| **`Stream.toList()`** (16) | used throughout services/mappers (unmodifiable result) |
| **`var`** (10) | `DoctorService.list` |
| **`HexFormat`** (17) | `AuthServiceImpl.hash` |
| **`java.net.http.HttpClient`** (11) | `RestClientConfig` (HTTP/1.1, connect timeout) |
| **java.time** | `Instant`, `LocalDate`, `ZonedDateTime`, `YearMonth`, `Duration`, injectable `Clock` |
| Immutable collections | `List.of`, `Map.of`, `Set.of` |
| Virtual threads (21) | **not enabled** – `spring.threads.virtual.enabled: false` (see exercises) |

Lombok complements this: `@RequiredArgsConstructor` (constructor injection), `@Getter/@Setter` on entities,
`@Slf4j`.

---

## 17. Study notes

* **Stateless JWT** = no `HttpSession`; scale horizontally without sticky sessions. Trade-off: access tokens cannot be
  revoked → keep them short (15 min) and make refresh tokens revocable (DB hash).
* **Why hash refresh tokens?** Same reason as passwords: stored values must not be usable if leaked. SHA-256 is
  enough because tokens are high-entropy (no need for BCrypt).
* **Rotation + reuse detection** turns a stolen refresh token into a detectable event: the legitimate client and the
  thief cannot both keep refreshing.
* **`@Transactional(noRollbackFor=…)`** – runtime exceptions normally roll back; here we *want* to commit the
  mass revocation and still return 401.
* **`REQUIRES_NEW` for audit** – the audit row is committed independently of the caller's outcome.
* **`@TransactionalEventListener(AFTER_COMMIT)` + `@Async`** – avoids the classic bug "background job reads a row that
  is not committed yet" and keeps the HTTP response fast.
* **Keep transactions short** – never hold a pooled connection across a remote call (chat, analyze, ingest).
* **404 vs 403 for foreign resources** – 404 prevents ID enumeration.
* **Fetch joins** (`join fetch d.user`) solve N+1 with `open-in-view=false`.
* **DB constraint as the final arbiter** – application conflict check + partial unique index =
  correct under concurrency.
* **Magic bytes** – never trust the client's `Content-Type` or file extension.
* **Path traversal** – normalise and check `startsWith(root)`.
* **ProblemDetail (RFC 7807)** – machine-readable errors with stable `type` URIs.
* **Typed config** – `@ConfigurationProperties` records + `@DefaultValue` give compile-time safety and defaults.

---

## 18. Interview Q&A

**Q1. Walk me through what happens when a request with a JWT hits the API.**
Tomcat → Spring Security `FilterChainProxy` → CORS → header writer → `JwtAuthenticationFilter` verifies HS256
signature, issuer, expiry and `type=access`, builds a `UserPrincipal` from claims and stores it in the
`SecurityContext` → `AuthorizationFilter` checks URL rules → DispatcherServlet → controller gets
`@AuthenticationPrincipal` → service (transactional proxy) → repository. Errors become ProblemDetail.

**Q2. Why doesn't the filter throw on an invalid token?**
So public endpoints still work and the response is produced in one place (`RestAuthenticationEntryPoint`) with
the token error as `detail`.

**Q3. How do you prevent a refresh token from being used as an access token?**
A `type` claim; `JwtService.parse` enforces the expected type.

**Q4. How does logout work with stateless JWTs?**
The refresh token is revoked in `refresh_tokens`; the access token naturally expires within 15 minutes.

**Q5. What happens if an attacker replays an old refresh token?**
It is found but already revoked → all of the user's refresh tokens are revoked, `TOKEN_REUSE_DETECTED` is audited,
401 is returned, and the commit happens thanks to `noRollbackFor`.

**Q6. Why BCrypt with strength 10?**
Adaptive, salted, deliberately slow hash; 10 is Spring's default cost and a reasonable latency/security balance
(tens of milliseconds per hash on typical server hardware); it can be raised later because the cost is stored in the hash.

**Q7. How do you stop double booking?**
Service-level overlap queries for both doctor and patient, plus a PostgreSQL partial unique index on
`(doctor_id, start_time) WHERE status='SCHEDULED'`; a `DataIntegrityViolationException` is translated to 409.

**Q8. Why is `ReportServiceImpl.analyze` not `@Transactional`?**
It calls the AI service (up to 60 s). It uses two short `TransactionTemplate` blocks so no DB connection is held.

**Q9. How does the async ingestion avoid reading uncommitted data?**
`@TransactionalEventListener(phase = AFTER_COMMIT)` fires only after commit; `@Async` moves it to the executor.

**Q10. What if the AI service is down?**
Chat returns a fallback reply (`agent=fallback`), ingestion marks the report `FAILED`, delete is best effort, analysis
returns 503.

**Q11. How is storage switched between local disk and S3?**
Strategy pattern: `FileStorageService` + two `@ConditionalOnProperty` implementations keyed by `app.storage.type`.

**Q12. Why records for DTOs?**
Immutable, concise, auto `equals/hashCode/toString`, natural JSON (de)serialization with Jackson, and good fit with
Bean Validation on components.

**Q13. Why is `BaseEntity.hashCode()` class-based?**
The id is generated on persist; an id-based hash would change and break `HashSet` membership. Class-based hash +
id-based `equals` is the Hibernate-recommended pattern.

**Q14. How do you test time-dependent logic?**
Inject `Clock`; use `Clock.fixed` in tests (slots, adherence windows, JWT expiry).

**Q15. How are validation errors returned?**
`GlobalExceptionHandler.handleMethodArgumentNotValid` → 400 ProblemDetail with an `errors` map field→message.

**Q16. How do you secure admin endpoints?**
URL rule `/api/v1/admin/** hasRole('ADMIN')` **and** `@PreAuthorize` on `AdminController` (`@EnableMethodSecurity`).

**Q17. Why disable CSRF?**
The API is stateless and uses bearer tokens in headers, not cookies, so browsers don't attach credentials
automatically.

**Q18. What does `forward-headers-strategy` do?**
Makes Spring trust `X-Forwarded-*` so redirects/URLs and `remoteAddr` reflect the original client behind ALB/nginx.

**Q19. How does the Java service talk to Python securely?**
Shared secret header `X-Internal-Api-Key`, plus `X-User-Id` for scoping; within Kubernetes NetworkPolicies limit who
can reach `backend-ai`.

**Q20. What would you change for production hardening?**
Testcontainers integration tests on real PostgreSQL, scheduled cleanup using `deleteExpired`, rate limiting on
`/auth/login`, distributed tracing (Micrometer Tracing + OTel), resilience4j circuit breaker on `AiServiceClient`,
a separate migration DB user, and virtual threads after load testing.

---

## 19. Practical exercises

1. **Expired refresh-token cleanup** – add `@EnableScheduling` and a `@Scheduled(cron = "0 0 3 * * *")` job that
   calls `RefreshTokenRepository.deleteExpired(now - 1 day)`. Write a unit test with a fixed clock.
2. **Testcontainers** – add `org.testcontainers:postgresql`, run Flyway V1–V3 against `postgres:16`, and assert
   that two concurrent bookings of the same slot produce exactly one 201 and one 409.
3. **Rate-limit login** – implement a filter (e.g. Bucket4j) for `POST /api/v1/auth/login` returning 429 ProblemDetail.
4. **Circuit breaker** – wrap `AiServiceClient.chat` with resilience4j; expose breaker state in Prometheus.
5. **Virtual threads** – set `spring.threads.virtual.enabled=true`, run a load test (k6/Gatling) against
   `/chat/.../messages` with a slow mock AI, and compare throughput and Hikari pool usage.
6. **Doctor endpoints** – add `GET /api/v1/doctors/me/appointments` restricted with `@PreAuthorize("hasRole('DOCTOR')")`
   and a `PATCH /appointments/{id}/complete` that only the linked doctor can call.
7. **Patient profile API** – expose `GET/PUT /api/v1/users/me/profile` for `patient_profiles` (blood group, height,
   allergies) with validation that mirrors the DB CHECK constraints.
8. **Tracing** – add `micrometer-tracing-bridge-otel` and verify `traceId` appears in the log pattern and is
   propagated to `backend-ai` via the `RestClient`.
9. **Schema validation** – run the app with `JPA_DDL_AUTO=validate` against PostgreSQL and fix any mapping mismatch
   you discover.
10. **Pagination everywhere** – convert `GET /reports` and `GET /health-metrics` to `PageResponse<T>` while keeping
    backward compatibility (e.g. a `paged=true` parameter).
