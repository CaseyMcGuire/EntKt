# :postgres

JDBC driver for PostgreSQL with DDL emission, predicate-to-SQL lowering,
introspection, and migration rendering.

## DDL

By default, `register()` is metadata-only. When you explicitly opt in
with `PostgresDriver(dataSource, autoDdl = true)`, it issues
`CREATE TABLE IF NOT EXISTS` from `EntitySchema.columns`. Type mapping:
`STRING`/`ENUM` -> `text`,
`BOOL` -> `boolean`, `INT` -> `integer`, `LONG` -> `bigint`, `FLOAT` -> `real`,
`DOUBLE` -> `double precision`, `INSTANT` -> `timestamptz`, `DATE` -> `date`,
`UUID` -> `uuid`, `BYTES` -> `bytea`. Primary keys for `AUTO_INT`/`AUTO_LONG` become
`serial`/`bigserial`. Unique fields and composite indexes emit
`CREATE INDEX` / `CREATE UNIQUE INDEX` statements.
Partial indexes append `WHERE predicate` when declared via `.where()`.

Schema field defaults are emitted by the migration path, not by `autoDdl`.
Generated creates apply declared defaults themselves. Raw SQL and raw driver
inserts rely on defaults installed in the database by migrations.

Edge FK columns emit a separate
`ALTER TABLE ... ADD CONSTRAINT fk_<table>_<column> FOREIGN KEY ...
ON DELETE ...` (CASCADE, SET_NULL, RESTRICT, or NO_ACTION — defaults inferred from
nullability) rather than an inline `REFERENCES`. An edge that declares
`.onUpdate(...)` with CASCADE, SET_NULL, or RESTRICT adds `ON UPDATE ...` to
the same statement; NO_ACTION adds nothing. An edge that declares
`constraintName` uses that name in place of `fk_<table>_<column>`, and a
key already in the database must carry the schema's name. An inline constraint
would require the target table to already exist, which is unsatisfiable
for mutually-referencing entities, so `registerAll()` runs two passes
over the batch: every table, then every constraint. Ordering within the
batch is therefore irrelevant.

`registerAll(schemas)` is the entry point; the generated `EntClient`
calls it with the complete `SCHEMAS` set before constructing any repo.
Re-registering an unchanged set does no I/O at all. `register(schema)`
is the single-entity form and fails with an actionable error if a
foreign key target is neither registered nor already in the database.

## Insert / update

`INSERT ... RETURNING *` and `UPDATE ... RETURNING *` with fully
parameterized bindings. Never rewrites the id through `update`.

`DATE` values bind and decode as `java.time.LocalDate` without a timestamp or
timezone conversion; SQL NULL stays null. Fixed date defaults use the same
calendar values in generated creates and migration SQL. See
[Date values](../docs/10-drivers.md#date-values) for PostgreSQL range and infinity behavior.

## Query

Predicate tree lowered to SQL; `AND`/`OR` nest naturally,
leaves bind parameters through a type-aware `PreparedStatement.bind(...)`,
edges become `EXISTS (SELECT 1 FROM target ...)` subqueries walking
registered `EdgeMetadata` (including junction-table joins for M2M edges).
`IN`/`NOT_IN` expand to placeholder lists
(empty IN short-circuits to `FALSE`, empty NOT IN to `TRUE`). String ops
use `LIKE` with safely built patterns.

`query(..., lockMode = QueryLockMode.ForUpdate)` appends `FOR UPDATE OF t0`
after ordering and pagination, locking the root alias only. It runs on the
transaction's pinned connection; root-driver calls are rejected before a
connection is borrowed. Traversal-source and edge-predicate subqueries receive
no locking clause, and eager loads remain ordinary reads. Native PostgreSQL
offset semantics apply. Generated full-client queries expose this through
`forUpdate()`; see [Locking Reads](../docs/04-queries.md#locking-reads).

## Identifier quoting

All identifiers wrapped in `"..."`. Values are never string-concatenated
into SQL.

## Transactions

`withTransaction(isolation = IsolationLevel.ReadCommitted) { ... }` selects
isolation for one transaction. The shared runtime enum also offers
`RepeatableRead` and `Serializable`; all three use native PostgreSQL semantics.
Omitting the parameter or passing null preserves the configured default and
issues no isolation command.

The driver applies `SET TRANSACTION ISOLATION LEVEL ...` before application code
runs. Commit or rollback clears this transaction-local setting without changing
the pooled session's default. Setup failures use the same rollback and outcome
certainty handling as failures in the block. No automatic retries or savepoints
are added. See [Transaction isolation](../docs/10-drivers.md#transaction-isolation)
for examples, locking behavior, and failure handling.

Serialization failures (`40001`) and deadlocks (`40P01`) are recognized across
canonical reads, mutation statements, and commit. At commit, a recognized conflict
with a server error response reports `NotCommitted`; an uncertain outcome stays
`OutcomeUnknown`, regardless of a later successful rollback. The original exception
is preserved as the conflict's cause. See
[Conflict reporting](../docs/10-drivers.md#conflict-reporting) for the shared
`EntConflictFailure` marker and application-handling guidance.

## Tests

`PostgresDriverTest` runs the full driver contract against
`postgres:16-alpine` via Testcontainers 2.0.4. Requires a running
Docker daemon.
