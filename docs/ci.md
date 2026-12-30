# Pull request CI

The GitHub Actions workflow at `.github/workflows/pull-request-ci.yml` runs
backend unit/API tests, PostgreSQL/Flyway integration tests, Docker worker
isolation tests, frontend checks, and Playwright E2E tests independently for
every pull request. It uses Java 25.0.3 (Temurin), Maven 3.9.15, Node.js
24.13.1, and npm 11.8.0. Maven and npm dependency downloads are cached. Test
reports are uploaded when their job fails.

## Run the same checks locally

Use the listed tool versions and run these commands from the repository root.
The backend tests use the `test` profile and an in-memory H2 database; they do
not require production credentials, a production database, or a deployment.

### Backend unit and API tests

```powershell
java -version
mvn --version
Set-Location tracelab-backend
mvn --batch-mode --no-transfer-progress test
Set-Location ..
```

### PostgreSQL and Flyway Testcontainers tests

These three opt-in tests start a disposable `postgres:16-alpine` Testcontainer
and stop it when the test class completes. They do not connect to the local
PostgreSQL service or require database credentials.

```powershell
docker info
Set-Location tracelab-backend
mvn --batch-mode --no-transfer-progress "-Dtracelab.postgres.integration-tests=true" "-Dtest=PostgresExecutionLobIntegrationTest" test
Set-Location ..
```

### Docker worker and JDI isolation tests

Build the worker image from the current backend source. The tests launch
disposable worker containers with `--rm`; no database or production credentials
are used.

```powershell
docker info
Set-Location tracelab-backend
$imageTag = "tracelab-java-worker:ci-local-$([guid]::NewGuid().ToString('N'))"
docker build --file Dockerfile.execution-worker --tag $imageTag .
$env:TRACELAB_EXECUTION_WORKER_IMAGE = $imageTag
mvn --batch-mode --no-transfer-progress "-Dtracelab.worker.integration-tests=true" "-Dtest=DisposableExecutionWorkerTest" test
$testExitCode = $LASTEXITCODE
Remove-Item Env:TRACELAB_EXECUTION_WORKER_IMAGE
docker image rm $imageTag
if ($testExitCode -ne 0) { exit $testExitCode }
Set-Location ..
```

Testcontainers manages the disposable PostgreSQL container lifecycle; worker
containers are removed by Docker after each run. The CI jobs also remove
leftover test containers in their isolated runners, including when a test
fails. Do not use `docker system prune`, reset Docker, or remove volumes to run
these checks.

### Frontend unit tests, lint, and production build

```powershell
node --version
npm --version
Set-Location tracelab-frontend
npm ci
New-Item -ItemType Directory -Force test-results | Out-Null
node --test --test-reporter=junit --test-reporter-destination=test-results/unit-tests.xml src/replayState.test.mjs
npm run lint
npm run build
Set-Location ..
```

### Playwright E2E tests with disposable PostgreSQL

The E2E suite needs Docker, Java 25, Maven 3.9.15, Node.js 24.13.1, npm 11.8.0,
and Chromium. Use separate PowerShell terminals for the database, backend,
frontend, and test runner. These commands create a fresh database container
without a volume; do not point them at your local or production database.

**Terminal 1 — disposable PostgreSQL** (keep this terminal open):

```powershell
$postgresName = "tracelab-e2e-postgres-$([guid]::NewGuid().ToString('N'))"
docker run --detach --rm --name $postgresName `
  --env POSTGRES_DB=tracelab_e2e `
  --env POSTGRES_USER=tracelab_e2e `
  --env POSTGRES_PASSWORD=tracelab-e2e-only-password `
  --publish 127.0.0.1::5432 postgres:16-alpine
$postgresPort = [int]((docker port $postgresName 5432/tcp).Split(':')[-1])
Write-Output "Use PostgreSQL host port $postgresPort in the backend terminal."
```

**Terminal 2 — build the worker and start the backend** (replace the port with
the value printed by Terminal 1; keep this terminal open):

```powershell
Set-Location tracelab-backend
$imageTag = "tracelab-java-worker:e2e-local-$([guid]::NewGuid().ToString('N'))"
docker build --file Dockerfile.execution-worker --tag $imageTag .
$env:TRACELAB_EXECUTION_WORKER_IMAGE = $imageTag
$env:TRACELAB_DB_URL = "jdbc:postgresql://127.0.0.1:<postgresPort>/tracelab_e2e"
$env:TRACELAB_DB_USERNAME = "tracelab_e2e"
$env:TRACELAB_DB_PASSWORD = "tracelab-e2e-only-password"
$env:TRACELAB_FLYWAY_ENABLED = "true"
$env:TRACELAB_JWT_SECRET = "TraceLab-e2e-only-signing-secret-with-at-least-32-bytes"
$env:TRACELAB_CORS_ALLOWED_ORIGINS = "http://127.0.0.1:5173,http://localhost:5173"
mvn --batch-mode --no-transfer-progress -Dspring-boot.run.profiles=dev spring-boot:run
```

**Terminal 3 — start the frontend** (keep this terminal open):

```powershell
Set-Location tracelab-frontend
$env:VITE_API_BASE_URL = "http://127.0.0.1:8080"
npm ci
npm run dev -- --host 127.0.0.1 --port 5173 --strictPort
```

**Terminal 4 — verify health and run all E2E tests:**

```powershell
Invoke-RestMethod http://127.0.0.1:8080/api/health
Invoke-WebRequest http://127.0.0.1:5173/ | Select-Object StatusCode
Set-Location tracelab-frontend
npx playwright install chromium
npm run test:e2e
```

The backend runs with the `dev` profile because the `test` profile selects H2;
the environment above directs it to the disposable PostgreSQL database and
explicitly enables Flyway. Playwright writes failure screenshots and traces to
`tracelab-frontend/test-results/` and an HTML report to
`tracelab-frontend/playwright-report/`.

When finished, stop the backend and frontend with Ctrl+C. Stop only the named
database container from Terminal 1 with `docker stop $postgresName`; its `--rm`
flag removes that container. Remove only the image created by Terminal 2 with
`docker image rm $imageTag`. Worker containers are removed after each execution.
Do not prune Docker resources, reset Docker, or remove volumes.

Maven Surefire writes backend and integration reports to
`tracelab-backend/target/surefire-reports/`; the frontend unit-test command
writes its JUnit report to `tracelab-frontend/test-results/unit-tests.xml`.
