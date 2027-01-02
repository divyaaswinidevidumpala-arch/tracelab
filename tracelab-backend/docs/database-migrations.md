# PostgreSQL schema migrations and recovery

## Plan and schema baseline

Flyway owns PostgreSQL DDL. SQL migrations live in
`src/main/resources/db/migration`, use immutable ordered names such as
`V1__create_tracelab_schema.sql`, and are applied before Hibernate validates the
schema. Do not edit an applied migration; add a new version instead.

V1 creates `users`, `projects`, `executions`, and `trace_events`, their identity
keys, foreign keys, email uniqueness, and trace sequence uniqueness/index. The
execution `source_code`, `stdout`, and `stderr` columns are PostgreSQL `oid`
large-object references, matching the existing JPA `@Lob String` mappings.
Do not change these to `text` or `bytea` without a separately reviewed,
tested data-copy migration and an explicit compatibility decision.

An existing database must not receive V1 automatically. Before adopting one:

1. Stop application writes and capture a verified backup.
2. Obtain a read-only schema/catalog snapshot and compare every table, column
   type/length/nullability, identity, foreign key, unique constraint, and index
   with V1 and the JPA entities. Include large-object existence/read checks.
3. If any drift or unexpected object exists, stop and prepare a reviewed
   reconciliation migration; do not baseline or modify the database.
4. Only after an exact match, have an authorized operator invoke Flyway's
   explicit `baseline` operation at version `1` for the intended database and
   schema. `baseline-on-migrate` is deliberately false: application startup
   must fail rather than adopting an unknown non-empty schema.
5. Confirm the baseline row and schema again, then start the application. New
   migration versions can subsequently run through the normal serialized
   Flyway migration job.

Never point the PostgreSQL migration integration tests at a development or
production URL. The opt-in tests use Testcontainers and a fresh disposable
PostgreSQL 16 container. The pre-Flyway schema fixture is a static test snapshot
used to check explicit baseline behavior and that pre-existing rows and OID
payloads survive adoption.

## Production database configuration

- Activate the `prod` profile and set `TRACELAB_DB_URL`,
  `TRACELAB_DB_USERNAME`, and `TRACELAB_DB_PASSWORD` through the production
  secret/configuration manager. Require TLS with certificate and hostname
  verification (for example PostgreSQL `sslmode=verify-full`), and use a
  trusted CA.
- Keep migration credentials separate from the application runtime identity.
  Supply `TRACELAB_MIGRATION_DB_URL` (optional if the runtime URL is shared),
  `TRACELAB_MIGRATION_DB_USERNAME`, and `TRACELAB_MIGRATION_DB_PASSWORD` to the
  one-off migration task. The migration identity needs schema DDL rights; the
  runtime identity should have only application DML, identity-column, and
  required large-object access. Validate the exact grants against the deployed
  PostgreSQL major version.
- Flyway is disabled by default (`TRACELAB_FLYWAY_ENABLED=false`). Set
  `TRACELAB_FLYWAY_ENABLED=true` explicitly only on the controlled one-off
  migration task; leave it unset or false on regular application instances.
  Flyway uses its own JDBC credentials when supplied; Hibernate still validates
  through the application datasource.
- Configure connection limits/timeouts for the service and database capacity;
  monitor pool exhaustion, migration duration, errors, storage, and WAL/PITR
  health. Do not place credentials in source, command history, or logs.
- Production Hibernate mode is `validate`; schema changes belong in Flyway
  migrations, never `ddl-auto=update`, `create`, or `create-drop`.
- `application-test.yml` intentionally disables Flyway because its H2 schema is
  created/dropped for unit and API tests. PostgreSQL migration tests are a
  separate, explicit opt-in.

## Backup, restore, and rollout

The operational target is **RPO no more than 15 minutes** and **RTO no more
than 4 hours**. These targets require continuous WAL archiving/PITR (or an
equivalent managed service), tested backup retention, and timed restore drills;
they are not guaranteed by this application repository.

Before a migration, record the release, Flyway version/checksum, schema
inventory, key table counts, and representative OID reads. Take an encrypted,
access-controlled backup using a managed snapshot/PITR or a custom-format
`pg_dump` that explicitly includes large objects (`--blobs`). Record its
checksum and verify a restore to a separate isolated database. Do not restore
over the source as a test.

Run one migration job in a controlled maintenance window after writes are
paused or otherwise safely coordinated. Validate Flyway history, schema
objects, row counts, OID reads, login, project ownership/CRUD, execution history,
trace ordering, and application health before resuming normal traffic.

## Failure handling and rollback checklist

- Stop rollout on an unexpected schema, checksum, migration, validation, or
  post-migration verification error. Preserve the source database and logs.
- PostgreSQL transactional DDL normally rolls back this V1 as a unit, but
  operators must inspect the actual schema and Flyway history before retrying.
  Do not blindly run `repair`, `clean`, or a migration again.
- Prefer backward-compatible expand/contract migrations. Roll back application
  code only if it is compatible with the applied schema; do not assume a SQL
  down-migration can restore data.
- For an incompatible schema/data failure, restore the pre-migration backup to
  a separate instance, verify it, account for writes since the backup, and
  cut over only after approval. If restore would lose newer writes, prefer a
  reviewed forward correction or explicit data reconciliation.
- Keep the original database and backup intact until recovery and sign-off.
- After recovery, verify authentication, user/project ownership, executions,
  trace events, OID payload readability, and service/database monitoring.

## Verification commands

Run regular backend/API and non-container regression tests with:

```powershell
mvn test
```

Run the PostgreSQL migration, controlled-baseline, JPA validation, OID, and
database-backed API verification only when Docker is available and the tests
can create disposable containers:

```powershell
mvn "-Dtracelab.postgres.integration-tests=true" "-Dtest=PostgresExecutionLobIntegrationTest" test
```

The opt-in worker isolation/JDI tests also require a dedicated Linux Docker
engine and the worker image described in the README. Do not enable them against
an engine or database that contains development or production resources.
