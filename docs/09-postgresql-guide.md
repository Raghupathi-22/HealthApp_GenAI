# 09 – PostgreSQL Guide (HealthAI Platform)

> Scope: the relational database of the HealthAI Platform – **PostgreSQL 16** – as defined by the Flyway migrations in
> `backend-java/src/main/resources/db/migration`:
> `V1__init_schema.sql` (14 tables, FKs, CHECKs) and `V2__indexes.sql` (19 indexes incl. a partial unique index), plus
> `db/sample-data/V3__sample_data.sql` (demo data, loaded only outside AWS/prod). The Java mapping lives in
> `com.healthai.platform.domain.entity`.
> Items marked **(recommendation)** are not implemented in the repository.

---

## Table of contents

1. [Overview and conventions](#1-overview-and-conventions)
2. [Entity–relationship diagram](#2-entityrelationship-diagram)
3. [Table-by-table reference](#3-table-by-table-reference)
4. [Relationships and cardinality](#4-relationships-and-cardinality)
5. [Normalization decisions](#5-normalization-decisions)
6. [JSONB usage](#6-jsonb-usage)
7. [UUID primary keys](#7-uuid-primary-keys)
8. [Indexing strategy (V2)](#8-indexing-strategy-v2)
9. [Flyway migration workflow and best practices](#9-flyway-migration-workflow-and-best-practices)
10. [Sample data explained (V3)](#10-sample-data-explained-v3)
11. [JPA entity mapping per table](#11-jpa-entity-mapping-per-table)
12. [Common queries](#12-common-queries)
13. [Performance tuning](#13-performance-tuning)
14. [Backup and restore](#14-backup-and-restore)
15. [Amazon RDS specifics](#15-amazon-rds-specifics)
16. [Security](#16-security)
17. [Study notes](#17-study-notes)
18. [Interview Q&A](#18-interview-qa)
19. [Practical exercises](#19-practical-exercises)

---

## 1. Overview and conventions

| Convention | Rule in this schema |
|---|---|
| Database / user | `healthai` / `healthai` (password from env – `DB_PASSWORD`) |
| Primary keys | `UUID PRIMARY KEY DEFAULT gen_random_uuid()` (extension `pgcrypto` created in V1) |
| Timestamps | every table has `created_at` and `updated_at` `TIMESTAMPTZ NOT NULL DEFAULT now()` |
| Instants vs dates | moments in time → `TIMESTAMPTZ` (`start_time`, `recorded_at`, `scheduled_at`…); calendar values → `DATE` (`date_of_birth`, `report_date`, `start_date`); wall-clock → `TIME` (`doctor_availability.start_time`) |
| Enumerations | stored as `VARCHAR` + `CHECK (col IN (...))`, mapped with `@Enumerated(EnumType.STRING)` |
| Naming | snake_case tables (plural) and columns; constraints `uk_<table>_<col>`, `ck_<table>_<rule>`; indexes `idx_<table>_<cols>` |
| Deletes | child rows use `ON DELETE CASCADE` from `users`; `audit_logs.user_id` uses `ON DELETE SET NULL` |
| Schema owner | **Flyway** (Hibernate `ddl-auto=none`) |
| Time zone | Hibernate `jdbc.time_zone=UTC`; Java uses `Instant` |

Fourteen application tables plus Flyway's `flyway_schema_history`:

| Domain | Tables |
|---|---|
| Identity & auth | `users`, `refresh_tokens`, `patient_profiles` |
| Doctors & scheduling | `doctors`, `doctor_availability`, `appointments` |
| Documents & AI | `medical_reports`, `report_analyses` |
| Medications | `medications`, `medication_intakes` |
| Vitals | `health_metrics` |
| AI chat | `chat_sessions`, `chat_messages` |
| Compliance | `audit_logs` |

---

## 2. Entity–relationship diagram

```mermaid
erDiagram
    users ||--o{ refresh_tokens : "has"
    users ||--o| patient_profiles : "has profile"
    users ||--o| doctors : "is doctor"
    doctors ||--o{ doctor_availability : "works"
    users ||--o{ appointments : "books (patient_id)"
    doctors ||--o{ appointments : "attends (doctor_id)"
    users ||--o{ medical_reports : "uploads"
    medical_reports ||--o| report_analyses : "analysed by"
    users ||--o{ medications : "takes"
    medications ||--o{ medication_intakes : "logged as"
    users ||--o{ medication_intakes : "owns"
    users ||--o{ health_metrics : "records"
    users ||--o{ chat_sessions : "chats"
    chat_sessions ||--o{ chat_messages : "contains"
    users |o--o{ audit_logs : "acts (nullable)"

    users {
        uuid id PK
        varchar email UK "lower-case, 255"
        varchar password_hash "BCrypt, 100"
        varchar full_name "150"
        varchar role "PATIENT|DOCTOR|ADMIN"
        varchar phone "30"
        date date_of_birth ">= 1900-01-01"
        varchar gender "20"
        boolean enabled "default true"
        timestamptz last_login_at
        timestamptz created_at
        timestamptz updated_at
    }
    refresh_tokens {
        uuid id PK
        uuid user_id FK
        varchar token_hash UK "SHA-256 hex, 64"
        timestamptz expires_at
        boolean revoked
        timestamptz revoked_at
        timestamptz created_at
        timestamptz updated_at
    }
    patient_profiles {
        uuid id PK
        uuid user_id FK, UK
        varchar blood_group "A+..O-"
        numeric height_cm "5,2 (0-300)"
        text allergies
        text chronic_conditions
        varchar emergency_contact "255"
        timestamptz created_at
        timestamptz updated_at
    }
    doctors {
        uuid id PK
        uuid user_id FK, UK
        varchar specialty "100"
        varchar qualification "255"
        integer years_experience ">= 0"
        numeric consultation_fee "10,2 >= 0"
        numeric rating "2,1 (0-5)"
        text bio
        timestamptz created_at
        timestamptz updated_at
    }
    doctor_availability {
        uuid id PK
        uuid doctor_id FK
        integer day_of_week "1=Mon..7=Sun"
        time start_time
        time end_time "> start_time"
        timestamptz created_at
        timestamptz updated_at
    }
    appointments {
        uuid id PK
        uuid patient_id FK "users.id"
        uuid doctor_id FK "doctors.id"
        timestamptz start_time
        timestamptz end_time "> start_time"
        varchar status "SCHEDULED|COMPLETED|CANCELLED|NO_SHOW"
        varchar type "IN_PERSON|VIDEO"
        varchar reason "500"
        text notes
        timestamptz created_at
        timestamptz updated_at
    }
    medical_reports {
        uuid id PK
        uuid user_id FK
        varchar title "200"
        varchar report_type "LAB|IMAGING|PRESCRIPTION|DISCHARGE|OTHER"
        varchar file_name "255"
        varchar content_type "pdf|png|jpeg"
        bigint file_size "1..10485760"
        varchar storage_key "500"
        varchar status "UPLOADED|PROCESSING|INDEXED|FAILED"
        date report_date
        timestamptz uploaded_at
        varchar error_message "1000"
        timestamptz created_at
        timestamptz updated_at
    }
    report_analyses {
        uuid id PK
        uuid report_id FK, UK
        text summary
        jsonb findings "string[]"
        jsonb abnormal_values "object[]"
        jsonb recommendations "string[]"
        varchar risk_level "LOW|MEDIUM|HIGH"
        timestamptz created_at
        timestamptz updated_at
    }
    medications {
        uuid id PK
        uuid user_id FK
        varchar name "150"
        varchar dosage "100"
        varchar frequency "ONCE_DAILY..AS_NEEDED"
        jsonb times_of_day "HH:mm[]"
        date start_date
        date end_date ">= start_date"
        varchar instructions "1000"
        varchar prescribed_by "150"
        boolean active
        timestamptz created_at
        timestamptz updated_at
    }
    medication_intakes {
        uuid id PK
        uuid medication_id FK
        uuid user_id FK
        timestamptz scheduled_at
        timestamptz taken_at "required if TAKEN"
        varchar status "TAKEN|MISSED|SKIPPED"
        timestamptz created_at
        timestamptz updated_at
    }
    health_metrics {
        uuid id PK
        uuid user_id FK
        varchar metric_type "8 types"
        double_precision value ">= 0"
        double_precision secondary_value "required for BP"
        varchar unit "20"
        timestamptz recorded_at
        varchar notes "1000"
        timestamptz created_at
        timestamptz updated_at
    }
    chat_sessions {
        uuid id PK
        uuid user_id FK
        varchar title "200"
        timestamptz created_at
        timestamptz updated_at
    }
    chat_messages {
        uuid id PK
        uuid session_id FK
        varchar role "USER|ASSISTANT"
        text content
        varchar agent "50"
        jsonb sources "object[]"
        timestamptz created_at
        timestamptz updated_at
    }
    audit_logs {
        uuid id PK
        uuid user_id FK "nullable, SET NULL"
        varchar action "100"
        varchar entity_type "100"
        varchar entity_id "100"
        jsonb details
        varchar ip_address "45"
        varchar user_agent "500"
        timestamptz created_at
        timestamptz updated_at
    }
```

---

## 3. Table-by-table reference

Every table also has `id UUID PK DEFAULT gen_random_uuid()`, `created_at` and `updated_at`
(`TIMESTAMPTZ NOT NULL DEFAULT now()`); they are omitted from the column lists below.

### 3.1 `users` – accounts for patients, doctors and administrators

| Column | Type | Constraints | Purpose |
|---|---|---|---|
| `email` | `VARCHAR(255)` | NOT NULL, `uk_users_email` UNIQUE, `ck_users_email_lower CHECK (email = lower(email))` | login identifier; the CHECK forces the app to normalise case, making UNIQUE effectively case-insensitive |
| `password_hash` | `VARCHAR(100)` | NOT NULL | BCrypt string (`$2a$10$…`, 60 chars) |
| `full_name` | `VARCHAR(150)` | NOT NULL | display name |
| `role` | `VARCHAR(20)` | NOT NULL DEFAULT `'PATIENT'`, `ck_users_role IN ('PATIENT','DOCTOR','ADMIN')` | authorization (JWT `role` claim) |
| `phone` | `VARCHAR(30)` | – | contact |
| `date_of_birth` | `DATE` | `ck_users_dob` ≥ 1900‑01‑01 | demographics |
| `gender` | `VARCHAR(20)` | – | free text (`MALE`, `FEMALE`, `OTHER` in seed) |
| `enabled` | `BOOLEAN` | NOT NULL DEFAULT TRUE | disabled users cannot log in or refresh |
| `last_login_at` | `TIMESTAMPTZ` | – | set on login/registration |

Indexes: unique index behind `uk_users_email`.

### 3.2 `refresh_tokens` – hashed refresh JWTs (rotation / revocation)

| Column | Type | Constraints | Purpose |
|---|---|---|---|
| `user_id` | `UUID` | NOT NULL FK → `users(id)` ON DELETE CASCADE | owner |
| `token_hash` | `VARCHAR(64)` | NOT NULL, `uk_refresh_tokens_hash` UNIQUE | SHA-256 hex of the token (raw token never stored) |
| `expires_at` | `TIMESTAMPTZ` | NOT NULL | 7 days after issue by default |
| `revoked` | `BOOLEAN` | NOT NULL DEFAULT FALSE | set on rotation, logout or reuse detection |
| `revoked_at` | `TIMESTAMPTZ` | – | when revoked |

Indexes: unique on `token_hash`; `idx_refresh_tokens_user (user_id)` (bulk revoke); `idx_refresh_tokens_expires (expires_at)` (cleanup).

### 3.3 `patient_profiles` – 1:1 clinical profile

| Column | Type | Constraints | Purpose |
|---|---|---|---|
| `user_id` | `UUID` | NOT NULL FK → `users` CASCADE, `uk_patient_profiles_user` UNIQUE | enforces 1:1 |
| `blood_group` | `VARCHAR(5)` | CHECK in (`A+`,`A-`,`B+`,`B-`,`AB+`,`AB-`,`O+`,`O-`) or NULL | |
| `height_cm` | `NUMERIC(5,2)` | CHECK `0 < height_cm < 300` or NULL | exact decimal |
| `allergies` | `TEXT` | – | |
| `chronic_conditions` | `TEXT` | – | |
| `emergency_contact` | `VARCHAR(255)` | – | |

Created (empty) for every self-registered patient by `AuthServiceImpl.register`. No REST endpoint edits it yet.

### 3.4 `doctors` – doctor profile linked to a DOCTOR user

| Column | Type | Constraints | Purpose |
|---|---|---|---|
| `user_id` | `UUID` | NOT NULL FK → `users` CASCADE, `uk_doctors_user` UNIQUE | name/email/login come from `users` |
| `specialty` | `VARCHAR(100)` | NOT NULL | filter in `GET /doctors?specialty=` |
| `qualification` | `VARCHAR(255)` | – | |
| `years_experience` | `INTEGER` | NOT NULL DEFAULT 0, CHECK ≥ 0 | |
| `consultation_fee` | `NUMERIC(10,2)` | NOT NULL DEFAULT 0, CHECK ≥ 0 | money → NUMERIC, never float |
| `rating` | `NUMERIC(2,1)` | CHECK 0–5 or NULL | e.g. 4.8 |
| `bio` | `TEXT` | – | |

Indexes: unique on `user_id`; `idx_doctors_specialty ON doctors (lower(specialty))` – an **expression index** matching
the JPQL `lower(d.specialty) = lower(:specialty)`.

### 3.5 `doctor_availability` – weekly recurring working windows

| Column | Type | Constraints | Purpose |
|---|---|---|---|
| `doctor_id` | `UUID` | NOT NULL FK → `doctors` CASCADE | |
| `day_of_week` | `INTEGER` | CHECK 1–7 (1 = Monday, ISO-8601, same as Java `DayOfWeek.getValue()`) | |
| `start_time` | `TIME` | NOT NULL | in the clinic time zone (`CLINIC_TIMEZONE`, default UTC) |
| `end_time` | `TIME` | NOT NULL, `ck_doctor_availability_window CHECK (end_time > start_time)` | |

Constraints/indexes: `uk_doctor_availability UNIQUE (doctor_id, day_of_week, start_time)`;
`idx_doctor_availability_doctor_day (doctor_id, day_of_week)`.

### 3.6 `appointments` – bookings of 30‑minute slots

| Column | Type | Constraints | Purpose |
|---|---|---|---|
| `patient_id` | `UUID` | NOT NULL FK → `users` CASCADE | the booking user |
| `doctor_id` | `UUID` | NOT NULL FK → `doctors` CASCADE | |
| `start_time` / `end_time` | `TIMESTAMPTZ` | NOT NULL, `ck_appointments_window (end_time > start_time)` | always 30 min apart (app rule) |
| `status` | `VARCHAR(20)` | NOT NULL DEFAULT `SCHEDULED`, CHECK in SCHEDULED/COMPLETED/CANCELLED/NO_SHOW | |
| `type` | `VARCHAR(20)` | NOT NULL DEFAULT `IN_PERSON`, CHECK in IN_PERSON/VIDEO | |
| `reason` | `VARCHAR(500)` | – | patient's reason |
| `notes` | `TEXT` | – | clinical notes |

Indexes: `idx_appointments_patient_start (patient_id, start_time)`, `idx_appointments_doctor_start (doctor_id, start_time)`,
`idx_appointments_status (status)` and the **partial unique index**
`uk_appointments_doctor_slot_active ON appointments (doctor_id, start_time) WHERE status = 'SCHEDULED'`
(race-condition guard against double booking; cancelled rows don't block the slot).

### 3.7 `medical_reports` – uploaded document metadata (bytes live on disk/S3)

| Column | Type | Constraints | Purpose |
|---|---|---|---|
| `user_id` | `UUID` | NOT NULL FK → `users` CASCADE | owner |
| `title` | `VARCHAR(200)` | NOT NULL | defaults to file name |
| `report_type` | `VARCHAR(20)` | CHECK LAB/IMAGING/PRESCRIPTION/DISCHARGE/OTHER | |
| `file_name` | `VARCHAR(255)` | NOT NULL | sanitised name |
| `content_type` | `VARCHAR(100)` | CHECK in `application/pdf`, `image/png`, `image/jpeg` | DB mirrors the app whitelist |
| `file_size` | `BIGINT` | CHECK `> 0 AND <= 10485760` | 10 MiB limit enforced twice |
| `storage_key` | `VARCHAR(500)` | NOT NULL | `reports/<userId>/<uuid>-<fileName>` – key in local dir or S3 |
| `status` | `VARCHAR(20)` | DEFAULT `UPLOADED`, CHECK UPLOADED/PROCESSING/INDEXED/FAILED | AI ingestion state machine |
| `report_date` | `DATE` | – | date on the document |
| `uploaded_at` | `TIMESTAMPTZ` | NOT NULL DEFAULT now() | sort key |
| `error_message` | `VARCHAR(1000)` | – | why ingestion failed |

Indexes: `idx_medical_reports_user_uploaded (user_id, uploaded_at DESC)`, `idx_medical_reports_status (status)`.

### 3.8 `report_analyses` – AI analysis, one per report

| Column | Type | Constraints | Purpose |
|---|---|---|---|
| `report_id` | `UUID` | NOT NULL FK → `medical_reports` CASCADE, `uk_report_analyses_report` UNIQUE | 1:1; re-analysis overwrites (upsert in code) |
| `summary` | `TEXT` | – | plain-language summary |
| `findings` | `JSONB` | NOT NULL DEFAULT `'[]'` | array of strings |
| `abnormal_values` | `JSONB` | NOT NULL DEFAULT `'[]'` | array of `{name, value, referenceRange, severity}` |
| `recommendations` | `JSONB` | NOT NULL DEFAULT `'[]'` | array of strings |
| `risk_level` | `VARCHAR(10)` | DEFAULT `LOW`, CHECK LOW/MEDIUM/HIGH | |

### 3.9 `medications`

| Column | Type | Constraints | Purpose |
|---|---|---|---|
| `user_id` | `UUID` | NOT NULL FK → `users` CASCADE | owner |
| `name` / `dosage` | `VARCHAR(150)` / `VARCHAR(100)` | NOT NULL | e.g. Metformin / 500 mg |
| `frequency` | `VARCHAR(20)` | CHECK ONCE_DAILY/TWICE_DAILY/THRICE_DAILY/WEEKLY/AS_NEEDED | |
| `times_of_day` | `JSONB` | NOT NULL DEFAULT `'[]'` | e.g. `["08:00","20:00"]` |
| `start_date` / `end_date` | `DATE` | start NOT NULL, `ck_medications_dates (end_date IS NULL OR end_date >= start_date)` | |
| `instructions` | `VARCHAR(1000)` | – | |
| `prescribed_by` | `VARCHAR(150)` | – | free text (not an FK to doctors) |
| `active` | `BOOLEAN` | NOT NULL DEFAULT TRUE | |

Index: `idx_medications_user_active (user_id, active)`.

### 3.10 `medication_intakes` – dose log for adherence

| Column | Type | Constraints | Purpose |
|---|---|---|---|
| `medication_id` | `UUID` | NOT NULL FK → `medications` CASCADE | |
| `user_id` | `UUID` | NOT NULL FK → `users` CASCADE | denormalised owner for fast per-user adherence |
| `scheduled_at` | `TIMESTAMPTZ` | NOT NULL | when the dose was due |
| `taken_at` | `TIMESTAMPTZ` | `ck_medication_intakes_taken (status <> 'TAKEN' OR taken_at IS NOT NULL)` | |
| `status` | `VARCHAR(10)` | CHECK TAKEN/MISSED/SKIPPED | |

Indexes: `idx_medication_intakes_medication_sched (medication_id, scheduled_at)`,
`idx_medication_intakes_user_sched (user_id, scheduled_at)`.

### 3.11 `health_metrics` – vitals & wellness readings

| Column | Type | Constraints | Purpose |
|---|---|---|---|
| `user_id` | `UUID` | NOT NULL FK → `users` CASCADE | |
| `metric_type` | `VARCHAR(30)` | CHECK HEART_RATE, BLOOD_PRESSURE, BLOOD_GLUCOSE, WEIGHT, SLEEP_HOURS, STEPS, SPO2, TEMPERATURE | |
| `value` | `DOUBLE PRECISION` | NOT NULL, CHECK ≥ 0 | systolic for BP |
| `secondary_value` | `DOUBLE PRECISION` | `ck_health_metrics_bp (metric_type <> 'BLOOD_PRESSURE' OR secondary_value IS NOT NULL)` | diastolic for BP |
| `unit` | `VARCHAR(20)` | NOT NULL | default per type in Java |
| `recorded_at` | `TIMESTAMPTZ` | NOT NULL | measurement time |
| `notes` | `VARCHAR(1000)` | – | |

Index: `idx_health_metrics_user_type_recorded (user_id, metric_type, recorded_at DESC)`.

### 3.12 `chat_sessions`

| Column | Type | Constraints | Purpose |
|---|---|---|---|
| `user_id` | `UUID` | NOT NULL FK → `users` CASCADE | owner |
| `title` | `VARCHAR(200)` | NOT NULL | "New conversation" or first message (≤ 60 chars) |

`updated_at` doubles as "last activity" (the service bumps it on every message).
Index: `idx_chat_sessions_user_updated (user_id, updated_at DESC)`.

### 3.13 `chat_messages`

| Column | Type | Constraints | Purpose |
|---|---|---|---|
| `session_id` | `UUID` | NOT NULL FK → `chat_sessions` CASCADE | |
| `role` | `VARCHAR(20)` | CHECK USER/ASSISTANT | |
| `content` | `TEXT` | NOT NULL | assistant content includes the medical disclaimer |
| `agent` | `VARCHAR(50)` | – | e.g. `report_agent`, `fallback` |
| `sources` | `JSONB` | NOT NULL DEFAULT `'[]'` | RAG citations `{documentId,title,page,snippet,score}` |

Index: `idx_chat_messages_session_created (session_id, created_at)`.

### 3.14 `audit_logs` – append-only audit trail

| Column | Type | Constraints | Purpose |
|---|---|---|---|
| `user_id` | `UUID` | FK → `users` **ON DELETE SET NULL**, nullable | actor (NULL for failed logins of unknown users) |
| `action` | `VARCHAR(100)` | NOT NULL | `AuditAction` name (e.g. `LOGIN_SUCCESS`) or `SYSTEM_SEED` |
| `entity_type` / `entity_id` | `VARCHAR(100)` | – | polymorphic reference, e.g. `medical_report` / UUID |
| `details` | `JSONB` | – | free-form context (`{"doctorId":…, "startTime":…}`) |
| `ip_address` | `VARCHAR(45)` | – | fits IPv6 text form |
| `user_agent` | `VARCHAR(500)` | – | truncated in Java |

Indexes: `idx_audit_logs_user_created (user_id, created_at DESC)`, `idx_audit_logs_action_created (action, created_at DESC)`.

---

## 4. Relationships and cardinality

| Parent → child | Cardinality | FK | On delete | Enforced by |
|---|---|---|---|---|
| users → refresh_tokens | 1 : N | `refresh_tokens.user_id` | CASCADE | FK |
| users → patient_profiles | 1 : 0..1 | `patient_profiles.user_id` | CASCADE | FK + UNIQUE |
| users → doctors | 1 : 0..1 | `doctors.user_id` | CASCADE | FK + UNIQUE |
| doctors → doctor_availability | 1 : N | `doctor_availability.doctor_id` | CASCADE | FK |
| users (patient) → appointments | 1 : N | `appointments.patient_id` | CASCADE | FK |
| doctors → appointments | 1 : N | `appointments.doctor_id` | CASCADE | FK |
| users → medical_reports | 1 : N | `medical_reports.user_id` | CASCADE | FK |
| medical_reports → report_analyses | 1 : 0..1 | `report_analyses.report_id` | CASCADE | FK + UNIQUE |
| users → medications | 1 : N | `medications.user_id` | CASCADE | FK |
| medications → medication_intakes | 1 : N | `medication_intakes.medication_id` | CASCADE | FK |
| users → medication_intakes | 1 : N | `medication_intakes.user_id` | CASCADE | FK (redundant path) |
| users → health_metrics | 1 : N | `health_metrics.user_id` | CASCADE | FK |
| users → chat_sessions | 1 : N | `chat_sessions.user_id` | CASCADE | FK |
| chat_sessions → chat_messages | 1 : N | `chat_messages.session_id` | CASCADE | FK |
| users → audit_logs | 0..1 : N | `audit_logs.user_id` | SET NULL | FK (nullable) |

Logical (not enforced) links:

* `chat_messages.sources[*].documentId` → `medical_reports.id` (inside JSONB).
* `medical_reports.id` ↔ the vector-store document id in the Python service (`document_id`).
* `medications.prescribed_by` is free text, not an FK to `doctors`.
* `audit_logs.entity_type/entity_id` is a polymorphic reference.

Deleting a user therefore removes all personal data (GDPR-style erasure) in one statement while the audit trail is
kept with an anonymised actor.

---

## 5. Normalization decisions

The schema is essentially in **3NF**, with a few deliberate exceptions:

| Decision | Normal form impact | Rationale |
|---|---|---|
| Doctor name/email stored only in `users`; `doctors` holds professional data | 3NF (no duplication) | one login model for all roles |
| `patient_profiles` split from `users` | vertical partitioning | keeps the hot `users` row narrow; clinical data optional |
| `medication_intakes.user_id` duplicates `medications.user_id` | **denormalised** (transitive dependency) | adherence queries filter by user + time without a join; ownership checks are cheap |
| `times_of_day` as JSONB array | violates 1NF strictly | small, always read/written as a whole, never queried individually by the API |
| `report_analyses.findings/recommendations/abnormal_values` as JSONB | non-1NF | AI output is document-shaped, variable and read as a unit |
| `chat_messages.sources` as JSONB | non-1NF | citation snapshot at answer time (must not change if a report is deleted) |
| `audit_logs.details` JSONB, polymorphic `entity_type/entity_id` | schemaless by design | append-only log with heterogeneous payloads |
| Enumerations as VARCHAR + CHECK instead of lookup tables or PG `ENUM` | – | readable rows, easy Flyway changes (alter CHECK), maps directly to `EnumType.STRING` |
| `appointments.end_time` stored although always start + 30 min | derived data | allows range-overlap queries (`start < :to AND end > :from`) and future variable-length slots |

---

## 6. JSONB usage

| Table.column | Shape | Written by | Read by |
|---|---|---|---|
| `medications.times_of_day` | `["08:00","20:00"]` | `MedicationServiceImpl.apply` (trimmed, distinct, sorted) | `MedicationMapper`; V3 uses `jsonb_array_elements_text` to generate intakes |
| `report_analyses.findings` | `["…","…"]` | `ReportServiceImpl.analyze` | `ReportMapper` |
| `report_analyses.abnormal_values` | `[{"name","value","referenceRange","severity"}]` | `ReportServiceImpl.toMaps` (camelCase keys) | `ReportMapper.toAbnormal` |
| `report_analyses.recommendations` | `["…"]` | `ReportServiceImpl.analyze` | `ReportMapper` |
| `chat_messages.sources` | `[{"documentId","title","page","snippet","score"}]` | `ChatServiceImpl.toMaps` | `ChatMapper.toSource` |
| `audit_logs.details` | object | `AuditService.log(..., Map.of(...))` | `AuditService.search` |

Mapping in Hibernate 6 needs no custom type: `@JdbcTypeCode(SqlTypes.JSON)` on a `List<String>`,
`List<Map<String,Object>>` or `Map<String,Object>` field; Jackson serialises it.

Why JSONB (not `JSON`): binary storage, de-duplicated keys, supports containment operators (`@>`, `?`) and GIN
indexes. Defaults of `'[]'::jsonb` + `NOT NULL` mean readers never handle SQL NULL for arrays.

Example JSONB queries:

```sql
-- analyses that flagged LDL
SELECT r.title, a.risk_level
FROM report_analyses a JOIN medical_reports r ON r.id = a.report_id
WHERE a.abnormal_values @> '[{"name": "LDL Cholesterol"}]';

-- expand abnormal values into rows
SELECT r.title, v->>'name' AS test, v->>'value' AS value, v->>'severity' AS severity
FROM report_analyses a
JOIN medical_reports r ON r.id = a.report_id
CROSS JOIN LATERAL jsonb_array_elements(a.abnormal_values) AS v;

-- assistant answers that cited a given report
SELECT m.created_at, left(m.content, 80)
FROM chat_messages m
WHERE m.sources @> '[{"documentId": "f0000000-0000-0000-0000-000000000001"}]';

-- medications taken in the evening
SELECT name FROM medications WHERE times_of_day ? '20:00';
```

No GIN indexes exist today (volumes are small and lookups are by FK). Add one only when such queries become hot:
`CREATE INDEX idx_report_analyses_abnormal_gin ON report_analyses USING gin (abnormal_values jsonb_path_ops);`
**(recommendation)**.

---

## 7. UUID primary keys

* Generated by the database default `gen_random_uuid()` (pgcrypto; also built into PostgreSQL 13+) **and** by
  Hibernate (`@GeneratedValue(strategy = GenerationType.UUID)` generates a random UUID in Java before insert, so the
  DB default is used only by raw SQL such as V3).
* Advantages: non-guessable ids in URLs (`/reports/{id}`) – combined with ownership checks this prevents enumeration;
  ids can be created client-side/offline; safe merging across environments; the same id is shared with the Python
  vector store (`document_id = medical_reports.id`).
* Costs: 16 bytes vs 8 for `BIGINT`; random v4 values scatter inserts across the B‑tree (more page splits, worse
  cache locality, larger WAL). At this application's scale this is acceptable. For very write-heavy tables consider
  time-ordered **UUIDv7** (native `uuidv7()` arrives in PostgreSQL 18; in Java generate it in the application)
  **(recommendation)**.
* V3 uses readable fixed UUIDs (`a000…01`, `b000…`, `d000…`) so demo data can be referenced across statements.

---

## 8. Indexing strategy (V2)

Principles: index **foreign keys** used in ownership filters, use **composite indexes in the order "equality columns
first, then range/sort column"**, add `DESC` where the API sorts newest-first, and use a **partial unique index** for
a business invariant.

| Index | Definition | Serves |
|---|---|---|
| `idx_refresh_tokens_user` | `(user_id)` | `revokeAllForUser` bulk update |
| `idx_refresh_tokens_expires` | `(expires_at)` | `deleteExpired(cutoff)` cleanup |
| `idx_doctors_specialty` | `(lower(specialty))` | `findBySpecialtyWithUser` (`lower(d.specialty) = lower(:s)`) |
| `idx_doctor_availability_doctor_day` | `(doctor_id, day_of_week)` | `findByDoctorIdAndDayOfWeekOrderByStartTime` (slot generation & validation) |
| `idx_appointments_patient_start` | `(patient_id, start_time)` | patient list, upcoming count/next, patient overlap check, appointments by month |
| `idx_appointments_doctor_start` | `(doctor_id, start_time)` | doctor schedule, doctor overlap check, slots of a day |
| `idx_appointments_status` | `(status)` | status filters (low selectivity – useful mainly for admin/reporting) |
| `uk_appointments_doctor_slot_active` | `UNIQUE (doctor_id, start_time) WHERE status='SCHEDULED'` | **double-booking guard** under concurrency |
| `idx_medical_reports_user_uploaded` | `(user_id, uploaded_at DESC)` | report list, top‑5 for dashboard, count |
| `idx_medical_reports_status` | `(status)` | finding PROCESSING/FAILED reports (ops / retries) |
| `idx_medications_user_active` | `(user_id, active)` | list with `?active=`, dashboard active count |
| `idx_medication_intakes_medication_sched` | `(medication_id, scheduled_at)` | intake history per medication |
| `idx_medication_intakes_user_sched` | `(user_id, scheduled_at)` | adherence window per user |
| `idx_health_metrics_user_type_recorded` | `(user_id, metric_type, recorded_at DESC)` | trends, latest-per-type, search |
| `idx_chat_sessions_user_updated` | `(user_id, updated_at DESC)` | session list |
| `idx_chat_messages_session_created` | `(session_id, created_at)` | history (asc) and last 20 (backward scan) |
| `idx_audit_logs_user_created` | `(user_id, created_at DESC)` | admin filter by user |
| `idx_audit_logs_action_created` | `(action, created_at DESC)` | admin filter by action |

Indexes created implicitly by V1 constraints: `uk_users_email`, `uk_refresh_tokens_hash`, `uk_patient_profiles_user`,
`uk_doctors_user`, `uk_doctor_availability (doctor_id, day_of_week, start_time)`, `uk_report_analyses_report`, plus
every primary key.

Observations worth knowing:

* **Email lookup** – Spring Data derives `findByEmailIgnoreCase` as `upper(email) = upper(?)`, which cannot use the
  plain unique index on `email`. Because a CHECK guarantees lower-case storage, either query with
  `findByEmail(email.toLowerCase())` or add `CREATE INDEX ON users (upper(email))` **(recommendation)**. Irrelevant for
  hundreds of users, important for millions.
* `findLatestPerType` uses a correlated `max(recorded_at)` subquery per type – served by the
  `(user_id, metric_type, recorded_at DESC)` index (index-only lookup of the max).
* `findTop20BySessionIdOrderByCreatedAtDesc` reads the `(session_id, created_at)` index backwards – B‑trees can be
  scanned in both directions, so a separate DESC index is unnecessary.
* The partial index is *smaller* than a full one and lets cancelled appointments coexist at the same start time.

Verify with `EXPLAIN (ANALYZE, BUFFERS)`:

```sql
EXPLAIN (ANALYZE, BUFFERS)
SELECT * FROM health_metrics
WHERE user_id = 'a0000000-0000-0000-0000-000000000002'
  AND metric_type = 'BLOOD_PRESSURE'
  AND recorded_at BETWEEN now() - interval '30 days' AND now()
ORDER BY recorded_at;
-- expect: Index Scan (Backward) using idx_health_metrics_user_type_recorded
```

---

## 9. Flyway migration workflow and best practices

### 9.1 How it runs here

* Dependencies: `flyway-core` + `flyway-database-postgresql` (Flyway 10 split DB support into modules).
* `spring.flyway.enabled=true`, `baseline-on-migrate=false`,
  `locations=${FLYWAY_LOCATIONS:classpath:db/migration,classpath:db/sample-data}` – schema scripts in
  `db/migration`, demo data in `db/sample-data`. `application-aws.yml` overrides the default to
  `classpath:db/migration` and the prod overlay sets `FLYWAY_LOCATIONS=classpath:db/migration`, so prod is
  schema-only while local, Docker Compose and the dev overlay load the demo data.
* At application startup (before JPA initialises) Flyway:
  1. takes a PostgreSQL advisory lock (safe when several pods start simultaneously),
  2. creates/reads `flyway_schema_history`,
  3. **validates** checksums of already-applied scripts (an edited script fails startup),
  4. applies pending versions in order, each in its own transaction (PostgreSQL supports transactional DDL),
  5. records version, description, checksum, execution time and success.
* Hibernate does **not** touch the schema (`ddl-auto=none`); set `JPA_DDL_AUTO=validate` to make Hibernate verify
  the mappings against the migrated schema.
* In Kubernetes the startup probe allows ~3 minutes for migrations + JVM warm-up.
* Tests (`application-test.yml`) disable Flyway and let Hibernate `create-drop` the schema on H2.

```mermaid
sequenceDiagram
    participant App as Spring Boot startup
    participant FW as Flyway
    participant PG as PostgreSQL
    App->>FW: migrate()
    FW->>PG: pg_advisory_lock
    FW->>PG: SELECT * FROM flyway_schema_history
    FW->>FW: validate checksums of V1..Vn
    loop each pending migration
        FW->>PG: BEGIN, run Vx__*.sql, INSERT history, COMMIT
    end
    FW->>PG: pg_advisory_unlock
    App->>App: init JPA EntityManagerFactory, start Tomcat
```

### 9.2 The three migrations

| Version | File | Content |
|---|---|---|
| 1 | `db/migration/V1__init_schema.sql` | `CREATE EXTENSION IF NOT EXISTS pgcrypto`; 14 tables with PKs, FKs, UNIQUE and CHECK constraints |
| 2 | `db/migration/V2__indexes.sql` | 18 secondary indexes + 1 partial unique index |
| 3 | `db/sample-data/V3__sample_data.sql` | demo users, doctors, availability, appointments, medications, intakes, metrics, report, analysis, chat, audit row (only when `db/sample-data` is a Flyway location) |

### 9.3 Best practices (and how they apply)

1. **Never edit an applied migration** – add `V4__...` instead. Checksum validation will stop the app otherwise.
2. **Naming**: `V<version>__<description>.sql` (two underscores). Use sequential integers or timestamps in teams to
   avoid collisions.
3. **One logical change per migration**, small and reviewable.
4. **Expand → migrate → contract** for zero-downtime with rolling deployments (two app versions run at once):
   add nullable column → deploy code writing both → backfill → add NOT NULL / drop old column in a later release.
5. **Large tables**: `CREATE INDEX CONCURRENTLY` cannot run inside a transaction. Flyway's PostgreSQL parser
   recognises such statements as non-transactional – keep them alone in their own migration (mixing them with
   transactional statements requires `spring.flyway.mixed=true`).
6. **Separate demo data from schema** – implemented: `V3__sample_data.sql` lives in `db/sample-data`, a separate
   Flyway location that is part of the default `spring.flyway.locations` (local/Docker/dev) but not of the `aws`
   profile default or the prod overlay's `FLYWAY_LOCATIONS=classpath:db/migration`, so production never loads demo
   users. Versions share one sequence across locations, so new schema scripts continue at `V4__…` either way.
7. **Repeatable migrations** (`R__views.sql`) for views/functions that are re-applied whenever their checksum changes.
8. **Run migrations with a privileged role, the app with a restricted role** (see §16) **(recommendation)**.
9. Keep CHECK constraints in sync with Java enums: adding an enum constant requires a migration that drops and
   recreates the CHECK, e.g.:

```sql
-- V4__add_metric_type_respiratory_rate.sql (example)
ALTER TABLE health_metrics DROP CONSTRAINT ck_health_metrics_type;
ALTER TABLE health_metrics ADD CONSTRAINT ck_health_metrics_type CHECK (metric_type IN
  ('HEART_RATE','BLOOD_PRESSURE','BLOOD_GLUCOSE','WEIGHT','SLEEP_HOURS','STEPS','SPO2','TEMPERATURE','RESPIRATORY_RATE'));
```

Useful commands:

```sql
SELECT installed_rank, version, description, success, installed_on, execution_time
FROM flyway_schema_history ORDER BY installed_rank;
```

```bash
# Maven plugin is not configured in the pom; migrations run via Spring Boot on startup.
./mvnw spring-boot:run                          # applies pending migrations
docker compose exec postgres psql -U healthai -d healthai -c '\dt'
```

---

## 10. Sample data explained (V3)

All passwords are **`Password@123`** – the script stores one real BCrypt hash
(`$2a$10$Wn1JPCHNaymoS3//5tkGf.wYyvIa0xqYyg6m2mw0UWne7N.5knO.K`) for every account.

| Account | Role | Id | Notes |
|---|---|---|---|
| `admin@healthai.com` | ADMIN | `a0000000-…-000000000001` | can call `/api/v1/admin/audit-logs` |
| `demo@healthai.com` | PATIENT | `a0000000-…-000000000002` | "Alex Morgan", owns all demo clinical data |
| `sarah.johnson@healthai.com` | DOCTOR | `b0000000-…-01` → doctor `d0000000-…-01` | Cardiology, 18 y, $150, 4.9 |
| `michael.chen@healthai.com` | DOCTOR | `b…-02` → `d…-02` | Endocrinology, 14 y, $140, 4.8 |
| `priya.sharma@healthai.com` | DOCTOR | `b…-03` → `d…-03` | General Medicine, 11 y, $90, 4.7 |
| `james.wilson@healthai.com` | DOCTOR | `b…-04` → `d…-04` | Dermatology, 22 y, $120, 4.6 |
| `emily.rodriguez@healthai.com` | DOCTOR | `b…-05` → `d…-05` | Neurology, 9 y, $160, 4.8 |

What else is generated (row counts at migration time):

| Table | Rows | How |
|---|---|---|
| `patient_profiles` | 1 | demo patient: O+, 178 cm, penicillin allergy, type 2 diabetes + stage 1 hypertension |
| `doctor_availability` | 25 | `CROSS JOIN generate_series(1,5)` → every doctor Mon–Fri 09:00–17:00 |
| `appointments` | 6 | 2 upcoming SCHEDULED (today+3 and today+8, shifted off weekends with `EXTRACT(ISODOW …)`), 2 COMPLETED (−20, −75 days, with notes), 1 CANCELLED (−45), 1 NO_SHOW (−110) |
| `medications` | 4 | Metformin 500 mg twice daily, Lisinopril 10 mg, Atorvastatin 20 mg (active) + Vitamin D3 weekly (inactive, ended) |
| `medication_intakes` | 56 | last 14 days × each `times_of_day` of the 3 active meds (2+1+1 per day); status decided by a deterministic modulo formula → mostly TAKEN, some MISSED/SKIPPED; `taken_at = scheduled + 12 min` when TAKEN |
| `health_metrics` | 240 | 30 days × 8 metric types, values shaped by `sin/cos` waves (BP slowly rising, weight increasing slightly) |
| `medical_reports` | 1 | "Complete Blood Count & Lipid Panel", LAB, status **INDEXED** (the file itself does not exist in storage) |
| `report_analyses` | 1 | MEDIUM risk, abnormal LDL 142 mg/dL, fasting glucose 126 mg/dL, HbA1c 6.9 % |
| `chat_sessions` / `chat_messages` | 1 / 2 | "Understanding my lab results": user question + `report_agent` answer with one source citing the report |
| `audit_logs` | 1 | `SYSTEM_SEED` row |

Techniques demonstrated in V3:

```sql
-- set-returning functions + LATERAL to generate rows
INSERT INTO medication_intakes (medication_id, user_id, scheduled_at, taken_at, status)
SELECT m.id, m.user_id, sched.ts,
       CASE WHEN st.status = 'TAKEN' THEN sched.ts + INTERVAL '12 minutes' END,
       st.status
FROM medications m
CROSS JOIN generate_series(1, 14) AS day_offset
CROSS JOIN LATERAL jsonb_array_elements_text(m.times_of_day) AS tod(t)
CROSS JOIN LATERAL (SELECT ((CURRENT_DATE - day_offset) + tod.t::time) AT TIME ZONE 'UTC' AS ts) AS sched
CROSS JOIN LATERAL (SELECT CASE WHEN (day_offset * 7 + ascii(m.name) + length(tod.t) * 3) % 11 = 0 THEN 'MISSED'
                                WHEN (day_offset * 5 + ascii(m.name)) % 17 = 0 THEN 'SKIPPED'
                                ELSE 'TAKEN' END AS status) AS st
WHERE m.active = TRUE;
```

* `date + time` gives a `timestamp`; `AT TIME ZONE 'UTC'` turns it into a `timestamptz` interpreted as UTC.
* Dates are relative to `CURRENT_DATE` **at the moment the migration runs** – the demo looks fresh right after the
  first start, but data ages afterwards (re-create the volume to refresh: `docker compose down -v`).
* `CROSS JOIN LATERAL (VALUES …)` builds the eight metric rows per day in a single statement.

---

## 11. JPA entity mapping per table

Common base (`BaseEntity`, `@MappedSuperclass`): `id` (`@Id @GeneratedValue(strategy = GenerationType.UUID)`,
not updatable), `createdAt` (`@CreationTimestamp`, not updatable), `updatedAt` (`@UpdateTimestamp`).
Associations are **unidirectional `@ManyToOne(fetch = LAZY, optional = false)`** from child to parent (the only
collection is `Doctor.availability`).

| Table | Entity | Associations | Special mappings |
|---|---|---|---|
| `users` | `User` | – | `@Enumerated(STRING) Role role`; `LocalDate dateOfBirth`; `Instant lastLoginAt` |
| `refresh_tokens` | `RefreshToken` | `@ManyToOne User user` | `isActive(now)` helper |
| `patient_profiles` | `PatientProfile` | `@OneToOne User user` (`unique = true`) | `BigDecimal heightCm (5,2)` |
| `doctors` | `Doctor` | `@OneToOne User user`; `@OneToMany(mappedBy="doctor", cascade=ALL, orphanRemoval=true) List<DoctorAvailability>` | `BigDecimal consultationFee (10,2)`, `rating (2,1)` |
| `doctor_availability` | `DoctorAvailability` | `@ManyToOne Doctor doctor` | `LocalTime startTime/endTime` ↔ `TIME` |
| `appointments` | `Appointment` | `@ManyToOne User patient`, `@ManyToOne Doctor doctor` | enums `status`, `type` with Java defaults |
| `medical_reports` | `MedicalReport` | `@ManyToOne User user` | `ReportType`, `ReportStatus` enums |
| `report_analyses` | `ReportAnalysis` | `@OneToOne MedicalReport report` (`unique = true`) | 3 × `@JdbcTypeCode(SqlTypes.JSON)`; `RiskLevel` |
| `medications` | `Medication` | `@ManyToOne User user` | JSONB `List<String> timesOfDay`; `MedicationFrequency` |
| `medication_intakes` | `MedicationIntake` | `@ManyToOne Medication`, `@ManyToOne User` | `IntakeStatus` |
| `health_metrics` | `HealthMetric` | `@ManyToOne User user` | `MetricType` (enum with behaviour); `Double value/secondaryValue` ↔ `DOUBLE PRECISION` |
| `chat_sessions` | `ChatSession` | `@ManyToOne User user` | – |
| `chat_messages` | `ChatMessage` | `@ManyToOne ChatSession session` | JSONB `List<Map<String,Object>> sources`; `ChatRole` |
| `audit_logs` | `AuditLog` | **none** – `UUID userId` as plain column | JSONB `Map<String,Object> details` |

Type mapping cheat-sheet:

| PostgreSQL | Java |
|---|---|
| `UUID` | `java.util.UUID` |
| `TIMESTAMPTZ` | `java.time.Instant` (UTC via `hibernate.jdbc.time_zone`) |
| `DATE` | `LocalDate` |
| `TIME` | `LocalTime` |
| `NUMERIC(p,s)` | `BigDecimal` |
| `DOUBLE PRECISION` | `Double` |
| `BIGINT` / `INTEGER` | `Long` / `Integer` |
| `BOOLEAN` | `boolean` |
| `VARCHAR` + CHECK | `enum` with `EnumType.STRING` |
| `JSONB` | `List`/`Map` with `@JdbcTypeCode(SqlTypes.JSON)` |
| `TEXT` | `String` (the `length` in `@Column` only affects DDL generation, i.e. the H2 test schema) |

Mapping notes:

* `EnumType.STRING` (never `ORDINAL`) – reordering Java constants cannot corrupt data, and the CHECK constraint
  double-checks values.
* `health_metrics.value` is a keyword in H2, which is why the test JDBC URL contains `NON_KEYWORDS=VALUE`; in
  PostgreSQL it is fine.
* `@OneToOne(fetch = LAZY)` on the owning side (`doctors.user_id`, `report_analyses.report_id`) works lazily because
  the FK is on the entity's own table.
* `AuditLog` intentionally has no `@ManyToOne` so audit writes never load users and survive user deletion.
* `hashCode` is class-based / `equals` id-based – safe for entities in `Set`s before and after persist.

---

## 12. Common queries

The SQL below mirrors what the Java services compute, so you can verify API results directly in `psql`.
`:uid` stands for the demo patient id. In `psql` run `\set uid '''a0000000-0000-0000-0000-000000000002'''` first
(the triple quotes make the substituted value a quoted literal), or replace `:uid` with the literal.

### 12.1 Medication adherence (last 30 days, same formula as `MedicationServiceImpl`)

```sql
-- overall: TAKEN / (TAKEN + MISSED + SKIPPED) * 100, one decimal
SELECT count(*) FILTER (WHERE status = 'TAKEN')   AS taken,
       count(*) FILTER (WHERE status = 'MISSED')  AS missed,
       count(*) FILTER (WHERE status = 'SKIPPED') AS skipped,
       round(100.0 * count(*) FILTER (WHERE status = 'TAKEN') / NULLIF(count(*), 0), 1) AS adherence_rate
FROM medication_intakes
WHERE user_id = :uid
  AND scheduled_at >= (current_date - 29)::timestamp AT TIME ZONE 'UTC'
  AND scheduled_at <  (current_date + 1)::timestamp AT TIME ZONE 'UTC';

-- daily series including days without logs (rate NULL)
SELECT d::date AS day,
       round(100.0 * count(i.*) FILTER (WHERE i.status = 'TAKEN') / NULLIF(count(i.*), 0), 1) AS rate
FROM generate_series(current_date - 29, current_date, interval '1 day') AS d
LEFT JOIN medication_intakes i
       ON i.user_id = :uid
      AND (i.scheduled_at AT TIME ZONE 'UTC')::date = d::date
GROUP BY d ORDER BY d;

-- per medication
SELECT m.name,
       round(100.0 * count(*) FILTER (WHERE i.status = 'TAKEN') / NULLIF(count(*), 0), 1) AS rate
FROM medications m JOIN medication_intakes i ON i.medication_id = m.id
WHERE m.user_id = :uid AND i.scheduled_at >= now() - interval '30 days'
GROUP BY m.name ORDER BY rate;
```

### 12.2 Available 30‑minute slots for a doctor on a date (same rules as `AppointmentServiceImpl.getSlots`)

```sql
WITH p AS (
    SELECT 'd0000000-0000-0000-0000-000000000001'::uuid AS doctor_id,
           (current_date + 3)                          AS d,
           'UTC'::text                                  AS tz
), slots AS (
    SELECT (gs AT TIME ZONE p.tz)                        AS slot_start,
           (gs AT TIME ZONE p.tz) + interval '30 minutes' AS slot_end
    FROM p
    JOIN doctor_availability w
      ON w.doctor_id = p.doctor_id AND w.day_of_week = EXTRACT(ISODOW FROM p.d)
    CROSS JOIN LATERAL generate_series(p.d + w.start_time,
                                       p.d + w.end_time - interval '30 minutes',
                                       interval '30 minutes') AS gs
)
SELECT s.slot_start, s.slot_end,
       s.slot_start > now()
       AND NOT EXISTS (SELECT 1 FROM appointments a, p
                       WHERE a.doctor_id = p.doctor_id
                         AND a.status = 'SCHEDULED'
                         AND a.start_time < s.slot_end
                         AND a.end_time   > s.slot_start) AS available
FROM slots s
ORDER BY s.slot_start;
```

Overlap rule for half-open intervals `[start, end)`: two ranges overlap iff `a.start < b.end AND a.end > b.start`.

### 12.3 Metric trends (daily averages, like `AnalyticsServiceImpl.buildTrend`)

```sql
SELECT (recorded_at AT TIME ZONE 'UTC')::date       AS day,
       round(avg(value)::numeric, 2)                 AS value,
       round(avg(secondary_value)::numeric, 2)       AS secondary_value
FROM health_metrics
WHERE user_id = :uid
  AND metric_type = 'BLOOD_PRESSURE'
  AND recorded_at >= (current_date - 29)::timestamp AT TIME ZONE 'UTC'
GROUP BY 1
ORDER BY 1;

-- summary stats + direction: compare first half vs second half of the daily points (±3 %)
WITH daily AS (
    SELECT (recorded_at AT TIME ZONE 'UTC')::date AS day, avg(value) AS v
    FROM health_metrics
    WHERE user_id = :uid AND metric_type = 'BLOOD_PRESSURE'
      AND recorded_at >= now() - interval '30 days'
    GROUP BY 1
), halves AS (
    SELECT v, ntile(2) OVER (ORDER BY day) AS half FROM daily
)
SELECT avg(v) FILTER (WHERE half = 1) AS first_half,
       avg(v) FILTER (WHERE half = 2) AS second_half,
       CASE WHEN avg(v) FILTER (WHERE half = 2) > 1.03 * avg(v) FILTER (WHERE half = 1) THEN 'UP'
            WHEN avg(v) FILTER (WHERE half = 2) < 0.97 * avg(v) FILTER (WHERE half = 1) THEN 'DOWN'
            ELSE 'STABLE' END AS trend
FROM halves;
```

(`ntile(2)` puts the middle day into the first half for odd counts, while the Java code skips it – results can differ
slightly.)

### 12.4 Latest reading per metric type (dashboard / overview)

```sql
SELECT DISTINCT ON (metric_type) metric_type, value, secondary_value, unit, recorded_at
FROM health_metrics
WHERE user_id = :uid
ORDER BY metric_type, recorded_at DESC;
```

`DISTINCT ON` is PostgreSQL-specific and very efficient with the `(user_id, metric_type, recorded_at DESC)` index;
the JPQL version in `HealthMetricRepository.findLatestPerType` uses a portable correlated subquery instead.

### 12.5 Appointments

```sql
-- upcoming for the patient (dashboard "next appointment")
SELECT a.start_time, u.full_name AS doctor, d.specialty, a.type
FROM appointments a JOIN doctors d ON d.id = a.doctor_id JOIN users u ON u.id = d.user_id
WHERE a.patient_id = :uid AND a.status = 'SCHEDULED' AND a.start_time > now()
ORDER BY a.start_time LIMIT 1;

-- appointments per month, last 6 months, cancelled excluded (analytics overview)
SELECT to_char(m, 'YYYY-MM') AS month, count(a.id) AS count
FROM generate_series(date_trunc('month', now()) - interval '5 months', date_trunc('month', now()), interval '1 month') AS m
LEFT JOIN appointments a
       ON a.patient_id = :uid AND a.status <> 'CANCELLED'
      AND date_trunc('month', a.start_time AT TIME ZONE 'UTC') = m
GROUP BY m ORDER BY m;

-- doctor utilisation next 7 days
SELECT u.full_name, count(*) AS booked
FROM appointments a JOIN doctors d ON d.id = a.doctor_id JOIN users u ON u.id = d.user_id
WHERE a.status = 'SCHEDULED' AND a.start_time BETWEEN now() AND now() + interval '7 days'
GROUP BY u.full_name ORDER BY booked DESC;
```

### 12.6 Operations & security queries

```sql
-- reports stuck in processing or failed (candidates for re-ingestion)
SELECT id, title, status, error_message, uploaded_at FROM medical_reports
WHERE status IN ('PROCESSING', 'FAILED') ORDER BY uploaded_at;

-- failed logins per IP in the last 24 h (brute force detection)
SELECT ip_address, count(*) AS failures, max(created_at) AS last_attempt
FROM audit_logs
WHERE action = 'LOGIN_FAILED' AND created_at > now() - interval '24 hours'
GROUP BY ip_address HAVING count(*) >= 5 ORDER BY failures DESC;

-- refresh-token reuse incidents
SELECT user_id, created_at, details FROM audit_logs WHERE action = 'TOKEN_REUSE_DETECTED' ORDER BY created_at DESC;

-- active sessions (non-revoked, non-expired refresh tokens) per user
SELECT u.email, count(*) FROM refresh_tokens t JOIN users u ON u.id = t.user_id
WHERE NOT t.revoked AND t.expires_at > now() GROUP BY u.email;

-- housekeeping equivalent of RefreshTokenRepository.deleteExpired
DELETE FROM refresh_tokens WHERE expires_at < now() - interval '1 day';
```

---

## 13. Performance tuning

| Area | Current state | Guidance |
|---|---|---|
| Connection pool | HikariCP `healthai-pool`, max 10 (20 in `aws`), min idle 2, 10 s timeout | Total connections = Java pods × pool size (the Python service does not use PostgreSQL). Keep well below RDS `max_connections` (derived from instance memory); with HPA scaling, budget for the max replica count. Consider RDS Proxy if many pods. |
| Transaction length | Slow AI calls run outside transactions; `open-in-view=false` | Keeps connections free; avoid adding remote calls inside `@Transactional`. |
| N+1 queries | `join fetch` in doctor/appointment queries | Check Hibernate statistics or `pg_stat_statements` for repetitive statements. |
| Slow-query logging | RDS parameter `log_min_duration_statement = 1000` | Lower temporarily (e.g. 200 ms) while investigating. |
| Query statistics | `shared_preload_libraries = pg_stat_statements` | `CREATE EXTENSION pg_stat_statements;` then sort by `total_exec_time`. |
| Indexes | V2 covers all API access paths | Validate with `EXPLAIN (ANALYZE, BUFFERS)`; drop unused (`pg_stat_user_indexes.idx_scan = 0`). |
| Growth tables | `health_metrics`, `medication_intakes`, `audit_logs`, `chat_messages` grow fastest | Monthly range partitioning on `recorded_at` / `created_at`; retention for `audit_logs` per compliance rules; BRIN indexes on append-only time columns. |
| Vacuum | default autovacuum | `refresh_tokens` sees many updates (revocations) and deletes – watch `n_dead_tup`; schedule the cleanup query. |
| Bulk writes | single-row inserts | For imports enable `hibernate.jdbc.batch_size` (UUIDs generated in Java allow batching). |
| Caching | none | Doctor directory is a good read-through cache candidate. |

```sql
-- top statements by total time
SELECT left(query, 80) AS query, calls, round(total_exec_time) AS total_ms, round(mean_exec_time, 2) AS mean_ms
FROM pg_stat_statements ORDER BY total_exec_time DESC LIMIT 10;

-- table bloat / vacuum health
SELECT relname, n_live_tup, n_dead_tup, last_autovacuum FROM pg_stat_user_tables ORDER BY n_dead_tup DESC;

-- unused indexes
SELECT relname, indexrelname, idx_scan FROM pg_stat_user_indexes WHERE idx_scan = 0;

-- current connections by state
SELECT state, count(*) FROM pg_stat_activity WHERE datname = 'healthai' GROUP BY state;
```

---

## 14. Backup and restore

### 14.1 Local / docker-compose (`postgres:16-alpine`, volume `postgres-data`)

```bash
# logical backup (custom format, compressed, parallel-restorable)
docker compose exec -T postgres pg_dump -U healthai -d healthai -Fc > healthai_$(date +%F).dump

# schema only / data only
docker compose exec -T postgres pg_dump -U healthai -d healthai --schema-only > schema.sql

# restore into a fresh database
docker compose exec -T postgres createdb -U healthai healthai_restore
docker compose exec -T postgres pg_restore -U healthai -d healthai_restore --no-owner < healthai_2026-12-05.dump

# reset the demo completely (re-runs V1..V3)
docker compose down -v && docker compose up -d
```

Because `flyway_schema_history` is part of the dump, a restored database is recognised as "already migrated" and
only newer migrations are applied on the next start.

### 14.2 Amazon RDS (from `deploy/terraform/modules/rds`)

| Setting | Value |
|---|---|
| Automated backups | `backup_retention_period = var.backup_retention_days` (default **7**), window `03:00-04:00` UTC |
| Point-in-time recovery | any second within the retention period (WAL archived by RDS) |
| Snapshots | `copy_tags_to_snapshot = true`; final snapshot `<name>-final` when `deletion_protection = true` |
| Retained backups on delete | `delete_automated_backups = false` |
| Maintenance window | `sun:04:30-sun:05:30`, `auto_minor_version_upgrade = true` |

Restore always creates a **new instance** (PITR or snapshot restore); then point `DB_URL` (ConfigMap / secret) to the
new endpoint and roll the deployment. Test restores regularly – an untested backup is not a backup.

---

## 15. Amazon RDS specifics

What the Terraform module actually provisions:

| Feature | Configuration | Why |
|---|---|---|
| Engine | PostgreSQL `16`, default class `db.t4g.medium` (Graviton) | matches local `postgres:16` |
| Storage | `gp3`, 20 GB with autoscaling up to 100 GB | no manual resizing |
| **Encryption at rest** | `storage_encrypted = true` with a dedicated **KMS CMK** (`enable_key_rotation = true`) | protects PHI in storage, snapshots and backups |
| **Multi-AZ** | `multi_az = var.db_multi_az` (module default `false`; enable for production) | synchronous standby in another AZ, automatic failover (~1–2 min); the DNS endpoint stays the same – Hikari reconnects |
| Network | private DB subnets, `publicly_accessible = false`, security group allowing 5432 **only from EKS node security groups** | no internet exposure |
| **Parameter group** (`postgres16`) | `rds.force_ssl = 1`, `log_min_duration_statement = 1000`, `log_connections = 1`, `shared_preload_libraries = pg_stat_statements` (pending-reboot) | TLS enforced, slow-query and connection logging, query statistics |
| **Performance Insights** | enabled, encrypted with the CMK, 7 days retention (free tier) | DB load by wait event / SQL / user |
| Enhanced Monitoring | 60 s interval with a dedicated IAM role | OS-level metrics |
| CloudWatch Logs | exports `postgresql` and `upgrade` logs | central log search & alarms |
| **Managed master password** | `manage_master_user_password = true`, secret encrypted with the CMK | RDS generates and rotates the master password in **Secrets Manager**; Terraform state never contains it |
| IAM DB authentication | `iam_database_authentication_enabled = true` | available for human/admin access with short-lived tokens (the app uses a password) |
| Deletion safety | `deletion_protection` variable, final snapshot | |
| Alarms (observability module) | CPU, free storage (< 20 %), freeable memory, connections | early warning |

How the application gets its credentials on AWS: the `aws` Spring profile expects `DB_URL`, `DB_USERNAME`,
`DB_PASSWORD` as environment variables. The External Secrets Operator copies them from Secrets Manager into the
Kubernetes secret `healthai-secrets`; the prod overlay sets
`DB_URL=jdbc:postgresql://<RDS_ENDPOINT>:5432/healthai?sslmode=require`. Because RDS rotates the managed master
secret, the safest production setup is a **separate application role** whose password is stored in its own secret
(see §16) instead of using the master user **(recommendation)**.

---

## 16. Security

### 16.1 Least-privilege roles (recommendation)

The repository uses one user (`healthai`) for both migrations and runtime. A hardened setup separates them:

```sql
-- run once as the RDS master user
CREATE ROLE healthai_owner NOLOGIN;                       -- owns the schema objects
CREATE ROLE healthai_migrator LOGIN PASSWORD '***' IN ROLE healthai_owner;   -- Flyway
CREATE ROLE healthai_app LOGIN PASSWORD '***';            -- Spring Boot runtime
CREATE ROLE healthai_readonly LOGIN PASSWORD '***';       -- analysts / support

REVOKE ALL ON SCHEMA public FROM PUBLIC;
GRANT USAGE ON SCHEMA public TO healthai_app, healthai_readonly;
GRANT SELECT, INSERT, UPDATE, DELETE ON ALL TABLES IN SCHEMA public TO healthai_app;
GRANT SELECT ON ALL TABLES IN SCHEMA public TO healthai_readonly;
ALTER DEFAULT PRIVILEGES FOR ROLE healthai_owner IN SCHEMA public
    GRANT SELECT, INSERT, UPDATE, DELETE ON TABLES TO healthai_app;
ALTER DEFAULT PRIVILEGES FOR ROLE healthai_owner IN SCHEMA public
    GRANT SELECT ON TABLES TO healthai_readonly;

-- audit trail is append-only for the application
REVOKE UPDATE, DELETE ON audit_logs FROM healthai_app;
```

Wire it with `spring.flyway.user/password` (migrator) and `spring.datasource.username/password` (app).

### 16.2 Transport security

* RDS: `rds.force_ssl = 1` rejects non-TLS connections; prod JDBC URL uses `sslmode=require`.
* Stronger: `sslmode=verify-full&sslrootcert=/path/global-bundle.pem` (Amazon RDS CA bundle) to also verify the
  server identity **(recommendation)**.
* Local docker-compose traffic stays on the private Docker network.

### 16.3 Row ownership

* Enforced in the **application**: every query includes the owner (`findByIdAndUserId`, `WHERE user_id = :uid`),
  and the user id comes only from the verified JWT. Foreign ids return 404.
* Defence in depth with PostgreSQL **Row-Level Security** **(recommendation)**:

```sql
ALTER TABLE medical_reports ENABLE ROW LEVEL SECURITY;
CREATE POLICY reports_owner ON medical_reports
    USING (user_id = current_setting('app.user_id')::uuid);
-- the app would run: SET LOCAL app.user_id = '<uuid from JWT>' at the start of each transaction
```

### 16.4 Data protection

* Passwords: BCrypt (cost 10); refresh tokens: SHA-256 hashes only.
* PHI (diagnoses, lab values, chat content) is encrypted at rest by RDS/KMS and S3 SSE; never log row contents.
* `ON DELETE CASCADE` supports account erasure; `audit_logs` keeps the event with `user_id = NULL`.
* CHECK constraints (content type, file size, enums, value ≥ 0) are a second validation layer against buggy or
  malicious writers.
* Network isolation: no public access, SG restricted to EKS nodes, Kubernetes NetworkPolicies in `deploy/k8s`.

---

## 17. Study notes

* **`TIMESTAMPTZ` stores an absolute instant** (normalised to UTC); it does *not* store the original zone. Use it for
  all events. `TIMESTAMP` (without tz) is just a wall-clock value.
* **`gen_random_uuid()`** – random v4 UUID; built into core since PostgreSQL 13 (pgcrypto kept for compatibility).
* **Partial unique index** = uniqueness for a subset of rows (`WHERE status='SCHEDULED'`). Classic for soft deletes and
  "only one active X".
* **Expression index** (`lower(specialty)`) is only used when the query uses the *same expression*.
* **Composite index order**: equality predicates first, range/sort last; the leftmost-prefix rule applies.
* **CHECK constraints** encode business invariants in the DB (e.g. `TAKEN ⇒ taken_at IS NOT NULL`).
* **JSONB** – great for document-like, read-as-a-whole data; keep relational data relational.
* **`ON DELETE CASCADE` vs `SET NULL`** – choose per relationship: personal data dies with the user, audit survives.
* **Flyway** – immutable, ordered, checksummed scripts; history table; advisory lock for concurrent starts.
* **`FILTER (WHERE …)`** aggregates and **`DISTINCT ON`** are idiomatic PostgreSQL for dashboards.
* **`generate_series` + `LATERAL`** create calendars, slots and synthetic data.
* **Multi-AZ ≠ read replica** – Multi-AZ is for availability (standby not readable); read replicas scale reads.

---

## 18. Interview Q&A

**Q1. Why UUID primary keys instead of BIGSERIAL?**
Non-guessable ids in URLs, generation outside the DB (Hibernate creates them before insert), easy cross-service
references (`document_id` in the AI vector store). Trade-off: bigger indexes and random inserts.

**Q2. How does the schema prevent double booking?**
Application overlap checks plus `CREATE UNIQUE INDEX … ON appointments (doctor_id, start_time) WHERE status='SCHEDULED'`.
Under concurrency the second insert fails with a unique violation, which Java maps to HTTP 409.

**Q3. Why does the partial index only include SCHEDULED?**
Cancelled/completed rows must not block reuse of the slot; a full unique index would.

**Q4. Is the partial index enough to stop *overlapping* (not identical) appointments?**
Only because all slots are aligned 30‑minute blocks. For arbitrary durations use an exclusion constraint:
`EXCLUDE USING gist (doctor_id WITH =, tstzrange(start_time, end_time) WITH &&) WHERE (status='SCHEDULED')`
(needs `btree_gist`).

**Q5. Why store enums as VARCHAR + CHECK?**
Readable, easy to evolve in migrations, matches `EnumType.STRING`; PG `ENUM` types are harder to modify and reorder.

**Q6. Why is `medication_intakes.user_id` duplicated?**
Deliberate denormalisation: adherence queries by user and time range use `(user_id, scheduled_at)` without joining
`medications`.

**Q7. When would you not use JSONB?**
When you need FK integrity, frequent partial updates, or the attributes are filtered/joined individually and
consistently – then model columns/tables.

**Q8. How are schema changes deployed with zero downtime?**
Backward-compatible Flyway migrations (expand/contract), run at startup under an advisory lock; rolling update keeps
old pods working against the new schema.

**Q9. What happens if someone edits `V1__init_schema.sql` after deployment?**
Flyway validation detects a checksum mismatch and the application refuses to start.

**Q10. How do you find slow queries in production?**
`log_min_duration_statement` (1 s) in CloudWatch Logs, `pg_stat_statements`, Performance Insights top SQL, then
`EXPLAIN (ANALYZE, BUFFERS)`.

**Q11. What does Multi-AZ give you and what not?**
Synchronous standby + automatic failover for HA; not read scaling and not protection against logical errors (use PITR).

**Q12. How is the master password protected?**
`manage_master_user_password = true` – RDS stores and rotates it in Secrets Manager, encrypted with a CMK; Terraform
never sees it.

**Q13. How would you enforce tenant/row isolation in the DB?**
Row-Level Security policies keyed on a session variable set per transaction, plus a non-superuser app role (RLS is
bypassed by owners/superusers unless `FORCE ROW LEVEL SECURITY`).

**Q14. Why `TIMESTAMPTZ` with `Instant`?**
Unambiguous instants; Hibernate writes UTC (`jdbc.time_zone=UTC`); presentation zones are a UI concern.

**Q15. How do you get the latest reading per metric type efficiently?**
`DISTINCT ON (metric_type) … ORDER BY metric_type, recorded_at DESC` with the composite index, or a lateral
`LIMIT 1` per type.

**Q16. How do you back up and restore?**
RDS automated backups (7 days, PITR) + manual snapshots; locally `pg_dump -Fc` / `pg_restore`. Restores create new
instances; test them.

---

## 19. Practical exercises

1. **Explore the seed** – connect with `psql` and answer: how many intakes were MISSED for Metformin? Which day had the
   highest systolic BP? Compare with `GET /api/v1/medications/adherence` and `/analytics/trends?type=BLOOD_PRESSURE`.
2. **Prove the race guard** – in two `psql` sessions, `BEGIN;` and insert the same SCHEDULED `(doctor_id, start_time)`;
   observe the second session block and then fail with `23505 unique_violation` after the first commits.
3. **Exclusion constraint** – write `V4__appointments_no_overlap.sql` using `btree_gist` and `tstzrange` and test an
   overlapping 10:15 booking.
4. **Email index** – run `EXPLAIN ANALYZE SELECT * FROM users WHERE upper(email)=upper('demo@healthai.com')`, add an
   expression index, compare plans.
5. **Partition `health_metrics`** – design a range-partitioned table by month with a migration plan
   (new table, copy, swap) and verify the JPA entity still works.
6. **Demo data on/off** – start the app once with `FLYWAY_LOCATIONS=classpath:db/migration` against an empty
   database and once with the default; compare `flyway_schema_history` (version 3 present or not) and explain how
   the `aws` profile / prod overlay keep demo users out of production.
7. **Least privilege** – implement §16.1 locally, configure `spring.flyway.user` and the datasource user separately,
   and confirm the app cannot `DELETE FROM audit_logs`.
8. **RLS** – enable RLS on `medical_reports`, set `app.user_id` with `SET LOCAL`, and show that another user's rows
   disappear.
9. **JSONB analytics** – list every abnormal value with severity `MEDIUM` or higher across all analyses using
   `jsonb_array_elements`, then add a GIN index and compare a containment query plan.
10. **Backup drill** – `pg_dump` the compose database, drop it, restore into a new DB, point `DB_URL` at it and verify
    Flyway reports "Schema is up to date".
11. **Retention job** – write SQL (and a Spring `@Scheduled` job) that deletes refresh tokens expired for more than a
    day and audit logs older than your retention policy, and check `pg_stat_user_tables.n_dead_tup` afterwards.
12. **RDS checklist** – read `deploy/terraform/modules/rds/main.tf` and list what you would change for production
    (`multi_az = true`, `deletion_protection = true`, longer retention, larger class, RDS Proxy, `verify-full` SSL).
