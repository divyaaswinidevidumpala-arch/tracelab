# TraceLab Backend

## Local development

The default `dev` profile uses PostgreSQL. Start the database from the workspace
root with `docker compose up -d postgres`, then run the backend with
`mvn spring-boot:run`.

The local database defaults match `docker-compose.yml`. Override them with
`TRACELAB_DB_URL`, `TRACELAB_DB_USERNAME`, and `TRACELAB_DB_PASSWORD` as needed.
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
