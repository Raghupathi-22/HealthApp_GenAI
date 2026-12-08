# HealthAI Platform – Java API (`backend-java`)

Spring Boot 3.3 / Java 21 REST API for patients: auth (JWT), profile, dashboard, medical reports (upload + AI analysis),
doctors & appointments, medications & adherence, health metrics & analytics, and AI chat (delegated to `backend-ai`).
It follows the shared integration contract (`/api/v1`, camelCase JSON, RFC 7807 errors).

## Architecture

```
controller  -> REST endpoints (OpenAPI @Tag/@Operation), @AuthenticationPrincipal for ownership
service     -> business rules (interfaces + impl), transactions, auditing
repository  -> Spring Data JPA (all queries scoped by user id)
domain      -> JPA entities + enums (UUID PKs, created_at/updated_at)
dto/mapper  -> Java records + plain mappers (no entity leaks)
security    -> JwtService, JwtAuthenticationFilter, SecurityConfig, CustomUserDetailsService, RestAuthenticationEntryPoint
client      -> AiServiceClient (RestClient, timeouts, X-Internal-Api-Key + X-User-Id, snake_case DTOs, fallbacks)
storage     -> FileStorageService: LocalFileStorageService | S3FileStorageService (STORAGE_TYPE)
audit       -> AuditService -> audit_logs (login, register, report upload/delete/analyze, bookings, ...)
exception   -> GlobalExceptionHandler -> ProblemDetail {type,title,status,detail,instance,errors?}
```

Database schema is owned by Flyway. Schema migrations live in `src/main/resources/db/migration`:
`V1__init_schema.sql` (tables, FKs, CHECKs), `V2__indexes.sql` (indexes incl. partial unique index against double booking).
Demo data lives separately in `src/main/resources/db/sample-data/V3__sample_data.sql` and is loaded only when that
location is listed in `spring.flyway.locations` (`FLYWAY_LOCATIONS`; default
`classpath:db/migration,classpath:db/sample-data`). The `aws` profile defaults to `classpath:db/migration` only,
and the prod Kubernetes overlay sets `FLYWAY_LOCATIONS=classpath:db/migration`, so demo users never reach prod.

Sample logins (local/Docker/dev only; password `Password@123`): `demo@healthai.com` (PATIENT), `admin@healthai.com` (ADMIN),
doctors e.g. `sarah.johnson@healthai.com` (DOCTOR).

## Run locally

Prerequisites: JDK 21 and a PostgreSQL 16 database `healthai` (user/password `healthai`), e.g.

```bash
docker run -d --name healthai-pg -e POSTGRES_DB=healthai -e POSTGRES_USER=healthai -e POSTGRES_PASSWORD=healthai -p 5432:5432 postgres:16
./mvnw spring-boot:run            # Windows: mvnw.cmd spring-boot:run
```

* Swagger UI: http://localhost:8080/swagger-ui.html (OpenAPI: `/v3/api-docs`)
* Health: `/actuator/health` (`/liveness`, `/readiness`), metrics: `/actuator/prometheus`

The AI service (`AI_SERVICE_URL`) is optional for local runs: chat returns a friendly fallback reply, report ingestion
marks the report `FAILED`, and analysis returns `503` until the AI service is reachable.

## Test

```bash
./mvnw -B verify
```

Tests use the `test` profile: H2 in PostgreSQL mode, Flyway disabled, `ddl-auto=create-drop` (no Docker needed).
They include unit tests (JwtService, AuthService, AppointmentService, MedicationService, AnalyticsService, AiServiceClient),
a `@WebMvcTest` for AuthController and a full-context `@SpringBootTest` smoke test.

## Docker

```bash
docker build -t healthai-backend-java .
docker run -p 8080:8080 -e SPRING_PROFILES_ACTIVE=docker -e DB_URL=jdbc:postgresql://postgres:5432/healthai healthai-backend-java
```

Multi-stage build (Maven -> layered Spring Boot jar -> `eclipse-temurin:21-jre-alpine`), runs as non-root UID 10001,
container-aware heap (`MaxRAMPercentage=75`), `HEALTHCHECK` on `/actuator/health/liveness`. Override `JAVA_OPTS` as needed.

## Configuration (environment variables)

| Variable | Default | Purpose |
|---|---|---|
| `DB_URL` | `jdbc:postgresql://localhost:5432/healthai` | JDBC URL |
| `DB_USERNAME` / `DB_PASSWORD` | `healthai` / `healthai` | DB credentials |
| `JWT_SECRET` | dev-only base64 key | HS256 key (base64, >= 256 bit) – **must** be overridden outside dev |
| `JWT_ACCESS_TTL_MINUTES` | `15` | Access-token lifetime |
| `JWT_REFRESH_TTL_DAYS` | `7` | Refresh-token lifetime (rotated on every refresh) |
| `AI_SERVICE_URL` | `http://localhost:8000` | Python AI service base URL |
| `INTERNAL_API_KEY` | `dev-internal-key` | Shared secret sent as `X-Internal-Api-Key` |
| `AI_CONNECT_TIMEOUT` / `AI_READ_TIMEOUT` | `5s` / `60s` | AI client timeouts |
| `STORAGE_TYPE` | `local` | `local` or `s3` |
| `STORAGE_LOCAL_DIR` | `/tmp/healthai-uploads` | Upload directory for local storage |
| `S3_BUCKET` / `AWS_REGION` | – / `us-east-1` | S3 storage (credentials via default AWS chain / IRSA); keys `reports/<userId>/<uuid>-<fileName>`, encrypted by the bucket's default SSE-KMS key |
| `CORS_ALLOWED_ORIGINS` | `http://localhost:3000,http://localhost:5173` | Comma-separated browser origins |
| `CLINIC_TIMEZONE` | `UTC` | Time zone of doctor availability windows used for slot generation |
| `JPA_DDL_AUTO` | `none` | Set to `validate` to check entity mappings against the Flyway schema |
| `FLYWAY_LOCATIONS` | `classpath:db/migration,classpath:db/sample-data` (`aws` profile: `classpath:db/migration`) | Flyway script locations; drop `db/sample-data` to skip demo data |
| `LOG_LEVEL` | `INFO` | Log level for `com.healthai` |

Profiles: `docker` (compose service names), `aws` (S3 storage by default, schema-only Flyway, Hikari pool 20,
`forward-headers-strategy: native`; active in prod via `SPRING_PROFILES_ACTIVE=docker,aws`; secrets are injected as env vars by the
External Secrets Operator, or via `SPRING_CONFIG_IMPORT=optional:aws-secretsmanager:<secret>` if Spring Cloud AWS is added),
`test` (H2).
