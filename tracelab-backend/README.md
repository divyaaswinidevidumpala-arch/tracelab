# TraceLab Backend

## Local development

The default `dev` profile uses PostgreSQL. Start the database from the workspace
root with `docker compose up -d postgres`, then run the backend with
`mvn spring-boot:run`.

The local database defaults match `docker-compose.yml`. Override them with
`TRACELAB_DB_URL`, `TRACELAB_DB_USERNAME`, and `TRACELAB_DB_PASSWORD` as needed.
Flyway is disabled by default for application instances. To run migrations
against the local development database, explicitly set
`TRACELAB_FLYWAY_ENABLED=true` for that run; Hibernate validates the resulting
schema. A non-empty database without Flyway history is not automatically
baselined; compare its schema and explicitly baseline it only after confirming
it matches V1. See
[docs/database-migrations.md](docs/database-migrations.md) for the adoption,
backup, verification, and rollback procedures.
The development profile contains a local-only JWT signing secret; set
`TRACELAB_JWT_SECRET` to a secret of at least 32 bytes outside local development.
`TRACELAB_JWT_EXPIRATION_MS` sets token lifetime in milliseconds, and
`TRACELAB_CORS_ALLOWED_ORIGINS` is a comma-separated list of allowed browser
origins.

## Authentication API

- `POST /api/auth/register` accepts `{"email":"...","password":"..."}` and
  returns a bearer token with the created user.
- `POST /api/auth/login` accepts the same fields and returns a bearer token.
- Registration requires a valid email and a password of 8 to 72 characters.
- Duplicate registrations return `409`; invalid credentials return `401`.

The `/api/health` endpoint remains public. Other API routes require the token in
an `Authorization: Bearer <token>` header.

## Isolated Java execution workers

Java source is compiled and traced in a disposable Linux OCI container. The API
requires access to a trusted Docker-compatible engine and a prebuilt worker
image; it fails closed with `EXECUTION_ERROR` if either is unavailable. Build
the image from the backend directory before starting the API:

```powershell
docker build -f Dockerfile.execution-worker -t tracelab-java-worker:dev .
```

Set `TRACELAB_DOCKER_COMMAND` if the Docker CLI is not named `docker`, and
`TRACELAB_EXECUTION_WORKER_IMAGE` to select a separately pinned worker image.
The API launches workers with no network, no host mounts or published ports,
read-only root filesystem, a non-root UID, dropped capabilities, the default
seccomp profile, no-new-privileges, and fixed CPU, memory, process, file-size,
and wall-time limits. Each container is removed after completion or timeout.
JDI runs inside the same isolated container as the compiled program and emits
the trace snapshots consumed by the existing execution history and replay APIs.

The API process must be able to control the container engine. Treat that
permission as host-administrator access: do not expose the API or its engine
socket publicly. Before production exposure, run the opt-in worker isolation
integration tests with a dedicated Linux Docker engine and review/pin both
container base images. Enable those tests with
`mvn "-Dtracelab.worker.integration-tests=true" test`; the worker image above
must already be built.
