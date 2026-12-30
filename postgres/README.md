# :postgres

JDBC driver for PostgreSQL with predicate-to-SQL lowering, introspection,
and migration rendering.

## Tables

`register()` is metadata-only and never changes the database; an
application's tables come from migrations. For tests and throwaway
databases, `PostgresTables.create(dataSource, schemas)` creates the missing
tables, indexes and foreign keys with the statements a generated migration
would contain. See the [driver guide](../docs/10-drivers.md#tables).

`registerAll(schemas)` is the entry point; the generated `EntClient`
calls it with the complete `SCHEMAS` set before constructing any repo.
Re-registering an unchanged set does no I/O at all. `register(schema)`
is the single-entity form.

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
