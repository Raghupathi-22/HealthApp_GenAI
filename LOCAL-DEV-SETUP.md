# 🛠 Local Dev Setup – IntelliJ (backend-ai + backend-java) + VS Code (frontend) + Chrome

This guide runs every service **from source** on your machine (no Docker for the apps):

| Service | Run from | Port | URL |
|---|---|---|---|
| PostgreSQL 16 | Docker (or local install) | 5432 | `localhost:5432` |
| `backend-ai` (FastAPI / Python) | IntelliJ | 8000 | http://localhost:8000/docs |
| `backend-java` (Spring Boot 3.3 / Java 21) | IntelliJ | 8080 | http://localhost:8080/swagger-ui.html |
| `frontend` (React + Vite) | VS Code terminal | 5173 | http://localhost:5173 |

**Start order:** PostgreSQL → backend-ai → backend-java → frontend → Chrome.

---

## Step 0 – Prerequisites

| Tool | Version | Check |
|---|---|---|
| JDK (Temurin) | 21 | `java -version` |
| Python | 3.11+ (3.12 recommended) | `python --version` |
| Node.js + npm | 20+ | `node -v`, `npm -v` |
| Docker Desktop (only for Postgres) | recent | `docker info` |
| IntelliJ IDEA | Ultimate, or Community + **Python** plugin | – |
| VS Code | any | – |

Make sure ports **5432, 8000, 8080, 5173** are free.

---

## Step 1 – Start PostgreSQL

**Option A – Docker (recommended).** From the `HealthAI-Platform` folder:

```powershell
cd C:\Users\rbanoth\Desktop\LearningHub\HealthAI-Platform
docker compose up -d postgres
docker compose ps          # wait until healthai-postgres is "healthy"
```

**Option B – Locally installed PostgreSQL 16.** Create the database and user once:

```sql
CREATE USER healthai WITH PASSWORD 'healthai';
CREATE DATABASE healthai OWNER healthai;
```

> You do **not** create tables yourself – Flyway in `backend-java` creates the schema and loads demo data on first start.

---

## Step 2 – Run `backend-ai` in IntelliJ

### 2.1 Open the project
1. IntelliJ → **File → Open** → select `HealthAI-Platform\backend-ai` → **Open as Project**.

### 2.2 Create the Python virtual environment
1. **File → Project Structure → SDKs → + → Add Python SDK → Virtualenv Environment → New**
   - Location: `HealthAI-Platform\backend-ai\.venv`
   - Base interpreter: Python 3.12
2. Set it as the **Project SDK**.
3. Open IntelliJ's **Terminal** (it activates `.venv` automatically) and install dependencies:

   ```powershell
   pip install -r requirements-dev.txt
   ```

   (If the terminal didn't activate it: `.\.venv\Scripts\Activate.ps1`.)

### 2.3 Create the Run Configuration
**Run → Edit Configurations → + → Python**

| Field | Value |
|---|---|
| Name | `backend-ai` |
| Module name (switch "Script path" to **Module name**) | `uvicorn` |
| Parameters | `app.main:app --reload --port 8000` |
| Working directory | `C:\Users\rbanoth\Desktop\LearningHub\HealthAI-Platform\backend-ai` |
| Python interpreter | the `.venv` created above |
| Environment variables | see below |

Environment variables (paste into the env-vars dialog):

```
AI_PROVIDER=mock;FAISS_INDEX_DIR=./data/faiss;INTERNAL_API_KEY=dev-internal-key;JWT_SECRET=gJP+dLeOPt37Go2CzRhj6g6lOtbfx/8nv6whVtHeks7iIp0Lchalsk61zmDIMIf79sSHoA+UHIkLHdZ8H4AQcA==;LOG_LEVEL=INFO
```

Notes:
- `AI_PROVIDER=mock` → no AWS account needed. Use `bedrock` (+ AWS credentials) only when you want real LLM calls.
- `FAISS_INDEX_DIR=./data/faiss` – the default `/data/faiss` is a Linux container path; use a local folder on Windows.
- `INTERNAL_API_KEY` **must be identical** in backend-ai and backend-java.
- `JWT_SECRET` here is the same default used by backend-java's `application.yml`, so tokens validate on both services.

### 2.4 Run & verify
Click ▶ **Run 'backend-ai'**. You should see `Uvicorn running on http://127.0.0.1:8000`.

- http://localhost:8000/health → `{"status":"ok", "provider":"mock", ...}`
- http://localhost:8000/docs → Swagger UI

> If `faiss` fails to import on Windows, the service automatically falls back to a NumPy index – that's fine.

---

## Step 3 – Run `backend-java` in IntelliJ

### 3.1 Open the project
1. IntelliJ → **File → Open** → select `HealthAI-Platform\backend-java\pom.xml` → **Open as Project** (a second window is fine).
2. Wait for Maven to import dependencies (bottom-right progress bar).
3. **File → Project Structure → Project → SDK = 21** (download Temurin 21 from that dialog if missing).
4. Enable Lombok annotation processing if prompted: **Settings → Build → Compiler → Annotation Processors → Enable**.

### 3.2 Create the Run Configuration
IntelliJ usually auto-detects `HealthAiApplication`. Otherwise: **Run → Edit Configurations → + → Spring Boot** (Ultimate) or **Application** (Community):

| Field | Value |
|---|---|
| Name | `backend-java` |
| Main class | `com.healthai.platform.HealthAiApplication` |
| JDK | 21 |
| Working directory | `C:\Users\rbanoth\Desktop\LearningHub\HealthAI-Platform\backend-java` |
| Active profiles | *(leave empty – default profile is for local dev)* |
| Environment variables | see below (all optional – these are the defaults) |

```
DB_URL=jdbc:postgresql://localhost:5432/healthai;DB_USERNAME=healthai;DB_PASSWORD=healthai;AI_SERVICE_URL=http://localhost:8000;INTERNAL_API_KEY=dev-internal-key;STORAGE_TYPE=local;STORAGE_LOCAL_DIR=C:/tmp/healthai-uploads;CORS_ALLOWED_ORIGINS=http://localhost:3000,http://localhost:5173
```

> Do **not** activate the `docker` or `aws` profiles locally – they point at container hostnames / AWS resources.

### 3.3 Run & verify
Click ▶ **Run 'backend-java'**. Look for `Started HealthAiApplication in ... seconds`. On first start, Flyway logs `Migrating schema ... to version 3` (schema + demo data).

- http://localhost:8080/actuator/health → `{"status":"UP"}`
- http://localhost:8080/swagger-ui.html → Swagger UI

Alternative without IntelliJ: `cd backend-java; .\mvnw.cmd spring-boot:run`

---

## Step 4 – Run `frontend` in VS Code

1. VS Code → **File → Open Folder** → `HealthAI-Platform\frontend`.
2. Open the integrated terminal (**Ctrl + `**):

   ```powershell
   npm install
   npm run dev
   ```

3. Vite prints `Local: http://localhost:5173/`.

The frontend calls `http://localhost:8080/api/v1` by default (see `src/utils/constants.js`), so no extra config is needed.
To point it elsewhere, create `frontend/.env.local` with `VITE_API_BASE_URL=http://<host>:<port>/api/v1` and restart `npm run dev`.

---

## Step 5 – Test from Chrome

1. Open **http://localhost:5173** in Chrome.
2. Log in with a demo account:

   | Role | Email | Password |
   |---|---|---|
   | Patient | `demo@healthai.com` | `Password@123` |
   | Admin | `admin@healthai.com` | `Password@123` |
   | Doctor | `sarah.johnson@healthai.com` | `Password@123` |

3. Suggested test flow (patient):
   - **Dashboard** loads (sample appointments, medications, vitals).
   - **Appointments** → book a slot with a doctor (Mon–Fri 09:00–17:00).
   - **Reports** → upload a *text-based* PDF → status goes `PROCESSING` → `INDEXED` → click **Analyze**.
   - **Chat / AI Assistant** → ask a question → reply comes from backend-ai (mock provider).
4. Keep **Chrome DevTools (F12)** open:
   - **Network** tab: requests go to `localhost:8080/api/v1/...` and should return `200/201`.
   - **Console** tab: no CORS errors.

---

## Step 6 – Debugging tips

- **Java breakpoints:** use 🐞 **Debug 'backend-java'** in IntelliJ instead of Run.
- **Python breakpoints:** use 🐞 **Debug 'backend-ai'** (remove `--reload` from Parameters if breakpoints don't hit).
- **React:** Chrome DevTools → **Sources** → `src/...` or install *React Developer Tools*.
- **Database:** IntelliJ **Database** tool window → `+` → PostgreSQL → `localhost:5432`, db/user/password `healthai`.
  Or pgAdmin: `docker compose --profile tools up -d pgadmin` → http://localhost:5050.

---

## Step 7 – Stop everything

1. IntelliJ: ⏹ Stop `backend-java` and `backend-ai`.
2. VS Code terminal: **Ctrl + C**.
3. Postgres: `docker compose stop postgres` (keeps data) or `docker compose down -v` (wipes DB, FAISS & uploads volumes).

---

## Troubleshooting

| Symptom | Fix |
|---|---|
| Java fails with `Connection refused ... 5432` | Postgres not running → Step 1 |
| `Port 8080/8000/5173 already in use` | `Get-NetTCPConnection -LocalPort 8080` → `Stop-Process -Id <PID>` |
| CORS error in Chrome console | `CORS_ALLOWED_ORIGINS` for backend-java must include `http://localhost:5173` |
| Login OK but every call returns 401 | Log out/in again; keep `JWT_SECRET` stable between restarts |
| Chat says "assistant temporarily unavailable" | backend-ai not running, or `INTERNAL_API_KEY` differs between services |
| AI returns 401 `Invalid internal API key` | Same `INTERNAL_API_KEY` on both services |
| Report stays `FAILED` | backend-ai down, or scanned/image PDF (no OCR) → upload a text PDF and click **Analyze** |
| `ModuleNotFoundError` in backend-ai | Wrong interpreter – select the `.venv` SDK and re-run `pip install -r requirements-dev.txt` |
| Flyway checksum/validation error | Schema changed after first run → `docker compose down -v` then `docker compose up -d postgres` |
| Want to run everything in Docker instead | `.\scripts\setup-local.ps1` → http://localhost:3000 |
