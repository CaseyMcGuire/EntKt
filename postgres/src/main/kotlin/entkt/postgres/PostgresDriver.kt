@file:OptIn(entkt.query.EntktInternal::class)

package entkt.postgres

import entkt.query.OrderField
import entkt.query.Predicate
import entkt.runtime.query.AggregateFunction
import entkt.runtime.query.AggregateResultRow
import entkt.runtime.query.QueryLockMode
import entkt.runtime.driver.DatabaseDriver
import entkt.runtime.driver.DriverTransactionResult
import entkt.runtime.driver.EdgeMetadata
import entkt.runtime.driver.EntitySchema
import entkt.runtime.driver.IsolationLevel
import entkt.runtime.driver.JsonColumnCodec
import entkt.runtime.driver.KotlinxJsonCodec
import entkt.runtime.result.TransactionFailureState
import entkt.runtime.result.TransactionExecutionGuard
import java.util.concurrent.ConcurrentHashMap
import javax.sql.DataSource

/**
 * A [DatabaseDriver] backed by a JDBC [DataSource] talking to PostgreSQL.
 *
 * Each call borrows one connection from the pool and runs a single
 * statement. The driver does no caching beyond the per-table
 * [EntitySchema] registry — every [insert]/[update]/[query] hits the
 * database.
 *
 * The schema registry is populated by [registerAll]. By default this is
 * metadata-only: it caches the [EntitySchema]s needed for query lowering
 * and persistence, but does not mutate the database. When [autoDdl] is
 * true, it also issues `CREATE TABLE IF NOT EXISTS`, index DDL, and
 * foreign key DDL derived from the schemas (run by [PostgresAutoDdl]).
 * Foreign keys go in as separate `ALTER TABLE ... ADD CONSTRAINT`
 * statements after every table in the batch exists, so ordering — and
 * therefore FK cycles — can't break auto-DDL.
 *
 * Predicate lowering ([PredicateSqlBuilder]) produces parameterized SQL:
 * leaves become `"col" op ?`, edge predicates become `EXISTS (... )`
 * subqueries walking the registered [EdgeMetadata]. No string
 * concatenation of user values ever happens — only of column and table
 * identifiers (which originate in generated code, never user input).
 *
 * This class is a facade: every operation is implemented once in
 * [PostgresOperations] as a function of an explicit connection, with
 * value conversion in [PostgresValueCodec]. [withTransaction] hands the
 * same operation core to a [PostgresTransactionalDriver] pinned to one
 * connection. An execution-local guard rejects calls through this root
 * driver while that transaction is active on the current thread; callers
 * must use the driver supplied to the block.
 */
class PostgresDriver(
  private val dataSource: DataSource,
  private val autoDdl: Boolean = false,
  /**
   * Codec used for all typed JSON encode/decode. Defaults to
   * kotlinx.serialization with `Json.Default`; pass e.g.
   * `KotlinxJsonCodec(Json { ignoreUnknownKeys = true })` to configure
   * kotlinx behavior, or a different codec (e.g. `io.entkt:jackson`'s
   * `JacksonJsonCodec`) to switch mappers — the codec's id must match the
   * `jsonMapper` the schema code was generated with, checked at [register].
   */
  private val jsonCodec: JsonColumnCodec = KotlinxJsonCodec(),
) : DatabaseDriver {

  private val schemas: MutableMap<String, EntitySchema> = ConcurrentHashMap()
  private val postgresAutoDdl = PostgresAutoDdl(dataSource)
  private val ops = PostgresOperations(schemas, PostgresValueCodec(jsonCodec))
  private val transactionExecutionGuard = TransactionExecutionGuard()

  /**
   * Serializes the mutating part of [registerAll] — validation, DDL,
   * and caching — so concurrent batches can't both decide the same
   * tables are missing and race to create them. The already-registered
   * fast path runs outside it.
   */
  private val registrationLock = Any()

  override fun registeredIdColumn(table: String): String =
    schemas[table]?.idColumnName ?: error("Unregistered table: $table")

  override fun <T> copyJsonValue(table: String, column: String, value: T): T =
    ops.copyJsonValue(table, column, value)

  /**
   * Borrow a pooled connection, run [block], and release it without
   * letting the release change what the caller observes.
   *
   * Deliberately not `dataSource.connection.use { ... }`: `use` calls
   * `close()` bare on the success path, so a close failure propagates.
   * Since every operation here runs in autocommit, the write is already
   * durable by then — reporting failure would invite a retry wrapper to
   * apply it a second time. See [closeAttributingFailure], and
   * [useQuietClose] for the same rule applied to statements and result
   * sets.
   *
   * That durability premise is checked, not assumed: a pool configured
   * with `autoCommit = false` would let every statement here run in an
   * implicit transaction nobody commits — the caller sees the write
   * succeed (RETURNING works inside the open transaction) and the
   * pool's release path rolls it back. Rejecting the connection up
   * front turns that silent data loss into a configuration error.
   * `getAutoCommit()` is client-side JDBC state, so the check costs no
   * round trip. [withTransaction] borrows its own connection and is
   * exempt: it disables autocommit itself and commits explicitly, so
   * the pool's setting doesn't affect its outcome.
   */
  private inline fun <T> withConnection(block: (java.sql.Connection) -> T): T {
    transactionExecutionGuard.checkClientOperation(null)
    val conn = dataSource.connection
    // A `finally` can't see the in-flight exception, so the catch
    // records it for the release to attach to.
    var propagating: Throwable? = null
    try {
      check(conn.autoCommit) {
        "PostgresDriver requires connections with autoCommit = true: every root operation " +
          "counts on its statement being durable when it returns, but this connection arrived " +
          "with autoCommit = false — its writes would be silently rolled back when the " +
          "connection is returned to the pool. Configure the pool with autoCommit = true, " +
          "or use withTransaction { } for explicitly transactional work."
      }
      return block(conn)
    } catch (e: Throwable) {
      propagating = e
      throw e
    } finally {
      closeAttributingFailure(conn, propagating)
    }
  }

  /**
   * Register one schema. Delegates to [registerAll] so both paths
   * share one implementation.
   *
   * A lone registration can only resolve foreign keys whose target
   * table already exists; for anything cyclic, pass the whole set to
   * [registerAll] instead. The error raised on an unresolved target
   * says so.
   */
  override fun register(schema: EntitySchema) = registerAll(listOf(schema))

  /**
   * Register a batch of schemas, materializing them under [autoDdl] in
   * two passes: every table first, then every foreign key.
   *
   * The two passes are the whole point. `CREATE TABLE` with an inline
   * `REFERENCES` requires its target to already exist, which is
   * unsatisfiable for mutually-referencing entities — codegen's
   * topological sort has to break such a cycle somewhere, and whichever
   * table lands first would reference one that doesn't exist yet. Once
   * every table is created before any constraint is added, registration
   * order stops mattering entirely and no constraint has to be deferred
   * or remembered.
   *
   * The sequence is:
   *
   *  1. compare each incoming schema against the in-memory registry
   *  2. return immediately if none are new — **no connection, no
   *     catalog lookup, no DDL**
   *  3. validate every new schema before mutating anything
   *  4. create all tables (and extensions, and indexes)
   *  5. add all foreign keys
   *  6. cache the new schemas only once all of that succeeded
   *
   * Step 2 is load-bearing, not an optimization. `withTransaction`
   * constructs a generated client *inside* the open transaction, so
   * this method also runs on a fully-registered driver; touching the database
   * there would put DDL inside every user transaction. It is also the
   * only part that runs unsynchronized — steps 3 through 6 hold
   * [registrationLock], since the DDL precedes the cache write and
   * concurrent batches would otherwise both find the same tables
   * missing.
   *
   * Step 6 leaves a failed batch retryable: nothing is cached, and the
   * DDL is idempotent, so the next attempt re-runs cleanly.
   */
  override fun registerAll(schemas: List<EntitySchema>) {
    // (1, 2) Hot path, deliberately outside the lock: when every
    // incoming schema is already registered and matches, there is
    // nothing to serialize. Registration re-runs on every generated
    // client construction, so this must stay free of both I/O and
    // lock contention.
    if (schemas.all { alreadyRegistered(it) }) return
    transactionExecutionGuard.checkClientOperation(null)

    // Everything past here mutates the database, so it runs one
    // batch at a time. A CAS on the schema cache can't stand in for
    // this: the cache write happens *after* the DDL, so two threads
    // would both classify the same tables as new and both execute
    // DDL before either reached the cache. Concurrent identical
    // `CREATE TABLE IF NOT EXISTS` can fail outright in Postgres
    // (duplicate key on pg_type_typname_nsp_index), and a batch that
    // loses a metadata conflict would already have written to the
    // database by the time it found out.
    //
    // Scope: one driver instance. Two drivers over the same database
    // — or two processes — still race, which is inherent to
    // convenience DDL and one more reason it isn't the migration path.
    synchronized(registrationLock) {
      // Re-derive inside the lock: a batch that ran while this one
      // waited may have registered some or all of these.
      val fresh = LinkedHashMap<String, EntitySchema>()
      for (schema in schemas) {
        val existing = this.schemas[schema.tableName] ?: fresh[schema.tableName]
        if (existing != null) checkSchemaMatches(existing, schema) else fresh[schema.tableName] = schema
      }
      if (fresh.isEmpty()) return

      // (3) Validate everything before creating anything, so a bad
      // schema late in the batch doesn't leave half a set materialized.
      for (schema in fresh.values) validateSchema(schema)

      if (autoDdl) {
        // Rendering rejects an invalid action, so it comes before any table is created.
        val foreignKeysPerSchema = postgresAutoDdl.renderForeignKeys(fresh.values)

        // (3.5) A pre-existing table that differs from its schema fails here.
        postgresAutoDdl.checkExistingTableBodies(fresh.values)

        // (4, 5) Every table first, then the foreign keys between them.
        withConnection { conn ->
          postgresAutoDdl.createTablesThenForeignKeys(conn, fresh.values, foreignKeysPerSchema)
        }
      }

      // (6) Cache only after the DDL succeeded, so a failed batch
      // stays retryable.
      for (schema in fresh.values) this.schemas[schema.tableName] = schema
    }
  }

  /**
   * True when [schema] is already registered as-is; throws when the
   * table is registered with different metadata.
   */
  private fun alreadyRegistered(schema: EntitySchema): Boolean {
    val existing = schemas[schema.tableName] ?: return false
    checkSchemaMatches(existing, schema)
    return true
  }

  /**
   * Reject anything this driver can't actually serve, before it
   * materializes or caches the schema.
   */
  private fun validateSchema(schema: EntitySchema) {
    // Reject native-storage columns whose codec this driver can't handle
    // (Postgres supports postgres.vector; everything else fails here).
    checkNativeStorageSupported(schema)
    checkRequiredOneConstraintsSupported(schema)
    // Reject typed JSON only if unsupported (Postgres supports it).
    checkTypedJsonSupported(schema)
    // Cross-check every JSON column against the configured codec: the
    // metadata records which mapper the code was GENERATED for; a
    // mismatch (regenerated with one mapper, driver configured with
    // another) must fail at startup, not at first read. Then let the
    // codec preflight anything it can't round-trip.
    for (col in schema.columns) {
      val meta = col.jsonMetadata ?: continue
      check(meta.mapperId == jsonCodec.id) {
        "${schema.tableName}.${col.name} was generated for JSON mapper '${meta.mapperId}', but this " +
          "driver is configured with codec '${jsonCodec.id}' — regenerate with " +
          "jsonMapper = \"${jsonCodec.id}\" or configure the matching codec"
      }
      jsonCodec.validate(schema.tableName, col)
    }
  }

  /**
   * Fail when [incoming] claims a table name already held by a
   * different [EntitySchema]. [EntitySchema] is a data class, so this
   * is a structural comparison — re-registering an equal-but-distinct
   * instance (two generated clients built from the same schema set)
   * passes.
   */
  private fun checkSchemaMatches(existing: EntitySchema, incoming: EntitySchema) {
    check(existing == incoming) {
      "Table '${incoming.tableName}' is already registered with different metadata — two entities " +
        "cannot share a table name on one driver. Register each schema set with its own " +
        "PostgresDriver, or rename the conflicting table.\n" +
        "  registered: $existing\n" +
        "  incoming:   $incoming"
    }
  }

  override fun insert(table: String, values: Map<String, Any?>): Map<String, Any?> =
    withConnection { ops.insert(it, table, values) }

  override fun insertIgnore(
    table: String,
    values: Map<String, Any?>,
    conflictColumns: List<String>,
  ): Map<String, Any?>? =
    withConnection { ops.insertIgnore(it, table, values, conflictColumns) }

  override fun update(table: String, id: Any, values: Map<String, Any?>): Map<String, Any?>? =
    withConnection { ops.update(it, table, id, values) }

  override fun byId(table: String, id: Any): Map<String, Any?>? =
    withConnection { ops.byId(it, table, id) }

  override fun query(
    table: String,
    predicates: List<Predicate<*>>,
    orderBy: List<OrderField<*>>,
    limit: Int?,
    offset: Int?,
    lockMode: QueryLockMode,
  ): List<Map<String, Any?>> {
    if (lockMode != QueryLockMode.None) requireTransactionForLocking("query(forUpdate)")
    return withConnection { ops.query(it, table, predicates, orderBy, limit, offset, lockMode) }
  }

  override val supportsQueryForUpdate: Boolean
    get() = true

  override val supportsRequiredOneConstraints: Boolean
    get() = true

  override val supportsQuerySkipLocked: Boolean
    get() = true

  override fun requireBindCapacity(minimumParameters: Long, table: String) =
    requirePostgresBindCapacity(minimumParameters, table)

  override fun directToManyWindowCapability(): entkt.runtime.driver.DirectToManyWindowCapability =
    entkt.runtime.driver.DirectToManyWindowCapability.NATIVE

  override fun queryDirectToMany(
    query: entkt.runtime.driver.DirectToManyQuery,
  ): entkt.runtime.driver.RelatedRows =
    withConnection { ops.queryDirectToMany(it, query) }

  override fun count(table: String, predicates: List<Predicate<*>>): Long =
    withConnection { ops.count(it, table, predicates) }

  override fun exists(table: String, predicates: List<Predicate<*>>): Boolean =
    withConnection { ops.exists(it, table, predicates) }

  override fun aggregate(
    table: String,
    function: AggregateFunction,
    column: String?,
    predicates: List<Predicate<*>>,
    groupBy: String?,
  ): List<AggregateResultRow> =
    withConnection { ops.aggregate(it, table, function, column, predicates, groupBy) }

  override fun delete(table: String, id: Any): Boolean =
    withConnection { ops.delete(it, table, id) }

  override fun insertMany(table: String, values: List<Map<String, Any?>>): List<Map<String, Any?>> =
    withConnection { ops.insertMany(it, table, values) }

  override fun updateMany(table: String, values: Map<String, Any?>, predicates: List<Predicate<*>>): Int =
    withConnection { ops.updateMany(it, table, values, predicates) }

  override fun deleteMany(table: String, predicates: List<Predicate<*>>): Int =
    withConnection { ops.deleteMany(it, table, predicates) }

  override fun deleteManyByIds(
    table: String,
    idColumn: String,
    ids: List<Any>,
    predicates: List<Predicate<*>>,
  ): List<Any> = withConnection { ops.deleteManyByIds(it, table, idColumn, ids, predicates) }

  // ---------- Transactions ----------

  /**
   * Run [block] against a connection-pinned driver inside one
   * transaction, reporting the outcome structurally per the
   * [DatabaseDriver.withTransaction] write-certainty contract: `Success`
   * only after a confirmed commit; an ordinary block failure with a
   * confirmed rollback is `Failed(exception, NotCommitted)`; a
   * failed rollback or an unconfirmed commit outcome is
   * `Failed(exception, OutcomeUnknown)`. A server-confirmed
   * serialization or deadlock rejection at commit is `NotCommitted`;
   * otherwise a later successful rollback cannot prove that the
   * failed COMMIT did not already take effect.
   * A `CancellationException` is rethrown only when rollback is
   * confirmed before commit; commit-time cancellation or an
   * unconfirmed rollback is `Failed(exception, OutcomeUnknown)`.
   * JVM `Error`s roll back and rethrow because the result algebra
   * stores only `Exception`s.
   *
   * **Cleanup never changes the observed outcome.** Three separate
   * failures can happen while unwinding — `rollback()`, restoring
   * `autoCommit`, and `close()` — and none of them may replace the
   * result the caller would otherwise see:
   *
   *  - A `rollback()` failure is attached to the outcome's stored
   *    (or propagating) exception via `addSuppressed` rather than
   *    reported in its place. It makes a block failure's outcome
   *    unknown, but cannot erase a server-confirmed commit rejection.
   *  - Connection-release failures after a **successful commit** are
   *    swallowed. Surfacing them would report failure for durably
   *    committed work, and any retry wrapper would then re-apply an
   *    already-applied transaction.
   *  - Connection-release failures on a failure path are attached to
   *    the stored (or propagating) exception as suppressed.
   *
   * `close()` runs even when restoring `autoCommit` throws — the two
   * are released independently so a failed restore can't leak the
   * pooled connection.
   */
  override fun <T> withTransaction(
    isolation: IsolationLevel?,
    block: (DatabaseDriver) -> T,
  ): DriverTransactionResult<T> {
    val executionToken = transactionExecutionGuard.enterTransaction()
    return try {
      runTransaction(isolation, block)
    } finally {
      transactionExecutionGuard.exitTransaction(executionToken)
    }
  }

  private fun <T> runTransaction(
    isolation: IsolationLevel?,
    block: (DatabaseDriver) -> T,
  ): DriverTransactionResult<T> {
    val conn = dataSource.connection
    // The exception the caller will observe — thrown (cancellation
    // / JVM errors / setup failures) or stored in Failed. Cleanup
    // failures attach here rather than supplanting the outcome.
    var attachTo: Throwable? = null
    // Whether commit or rollback completed on the connection. A rejected
    // commit still needs cleanup before restoring autocommit — see
    // [releaseConnection].
    var resolved = false
    try {
      conn.autoCommit = false
      val txDriver = PostgresTransactionalDriver(conn, this, ops)
      val result: T = try {
        applyTransactionIsolation(conn, isolation)
        block(txDriver)
      } catch (e: Throwable) {
        attachTo = e
        val rolledBack = rollbackAttributingFailure(conn, e)
        resolved = rolledBack
        if (e is java.util.concurrent.CancellationException && rolledBack) {
          // Pre-commit cancellation is safe to rethrow only
          // after rollback is confirmed.
          throw e
        }
        if (e !is Exception) {
          throw e
        }
        return DriverTransactionResult.Failed(
          e,
          if (rolledBack) TransactionFailureState.NotCommitted
          else TransactionFailureState.OutcomeUnknown,
        )
      } finally {
        txDriver.closed = true
      }
      // A block that swallowed a failed statement's error and
      // completed anyway cannot commit: the transaction is in
      // PostgreSQL's aborted state and pgjdbc would silently
      // turn the COMMIT into a ROLLBACK — success reported,
      // nothing persisted. Roll back and report the aborted
      // state as a failure instead.
      val aborted = try {
        transactionAborted(conn)
      } catch (inspectionFailure: Throwable) {
        attachTo = inspectionFailure
        val rolledBack = rollbackAttributingFailure(conn, inspectionFailure)
        resolved = rolledBack
        if (inspectionFailure is java.util.concurrent.CancellationException && rolledBack) {
          throw inspectionFailure
        }
        if (inspectionFailure !is Exception) {
          throw inspectionFailure
        }
        return DriverTransactionResult.Failed(
          inspectionFailure,
          if (rolledBack) TransactionFailureState.NotCommitted
          else TransactionFailureState.OutcomeUnknown,
        )
      }
      if (aborted) {
        val aborted = IllegalStateException(TRANSACTION_ABORTED_MESSAGE)
        attachTo = aborted
        val rolledBack = rollbackAttributingFailure(conn, aborted)
        resolved = rolledBack
        return DriverTransactionResult.Failed(
          aborted,
          if (rolledBack) TransactionFailureState.NotCommitted
          else TransactionFailureState.OutcomeUnknown,
        )
      }
      return try {
        conn.commit()
        resolved = true
        DriverTransactionResult.Success(result)
      } catch (commitFailure: Throwable) {
        attachTo = commitFailure
        if (commitFailure !is Exception) {
          resolved = rollbackAttributingFailure(conn, commitFailure)
          throw commitFailure
        }

        val conflict = classifyConflictException(commitFailure)
        val reported = conflict ?: commitFailure
        attachTo = reported
        val commitRejected = commitFailure is org.postgresql.util.PSQLException &&
          commitFailure.serverErrorMessage != null &&
          (conflict != null || commitFailure.sqlState?.startsWith("23") == true)

        // A recognized server rejection proves no commit occurred,
        // including integrity failures from deferred required-hasOne FKs.
        // Other failures (including cancellation) remain uncertain,
        // even if the subsequent connection-hygiene rollback succeeds.
        resolved = rollbackAttributingFailure(conn, reported)
        DriverTransactionResult.Failed(
          reported,
          if (commitRejected) TransactionFailureState.NotCommitted
          else TransactionFailureState.OutcomeUnknown,
        )
      }
    } catch (e: Throwable) {
      // Setup failures (autoCommit=false) and rethrown
      // cancellation / JVM errors pass through here.
      if (attachTo == null) attachTo = e
      throw e
    } finally {
      releaseConnection(conn, attachTo, resolved)
    }
  }

  /**
   * Apply before the transaction client or any application query is created.
   * SET TRANSACTION is transaction-local: commit/rollback clears it without
   * changing the pooled session's default or JDBC isolation setting.
   * Null deliberately issues no SQL and preserves the configured default.
   */
  private fun applyTransactionIsolation(conn: java.sql.Connection, isolation: IsolationLevel?) {
    if (isolation == null) return
    val sqlLevel = when (isolation) {
      IsolationLevel.ReadCommitted -> "READ COMMITTED"
      IsolationLevel.RepeatableRead -> "REPEATABLE READ"
      IsolationLevel.Serializable -> "SERIALIZABLE"
    }
    conn.createStatement().useQuietClose { statement ->
      statement.execute("SET TRANSACTION ISOLATION LEVEL $sqlLevel")
    }
  }

  /**
   * Release [conn], routing any failure into [propagating] as a
   * suppressed exception instead of throwing. See [withTransaction] for
   * why cleanup must never be the thing the caller observes, and
   * [restoreAutoCommit] for why the restore is conditional.
   */
  private fun releaseConnection(
    conn: java.sql.Connection,
    propagating: Throwable?,
    transactionResolved: Boolean,
  ) {
    restoreAutoCommit(conn, propagating, transactionResolved)
    // Deliberately a separate statement, not chained to the call
    // above: a failed autoCommit restore must not skip close() and
    // leak the connection.
    closeAttributingFailure(conn, propagating)
  }

  // ---------- Locking capabilities (transaction locking) ----------
  //
  // The root (non-transactional) driver advertises both row-lock
  // capabilities so the generated capability-preflight at save-start
  // accepts saves that need them — but the methods themselves only
  // do useful work inside a transaction (a `SELECT ... FOR UPDATE`
  // in auto-commit immediately releases the lock when the statement
  // completes, defeating the purpose). Callers must reach the
  // locking methods through the [PostgresTransactionalDriver]
  // returned inside [withTransaction]; the root driver enforces the
  // contract via the shared `requireTransactionForLocking` helper.

  override val supportsReadRowForUpdate: Boolean
    get() = true

  override fun readRowForUpdate(table: String, id: Any): Map<String, Any?>? {
    // Uniform contract enforcement (transaction locking): the
    // `DatabaseDriver.readRowForUpdate` interface contract requires
    // implementations to reject non-transactional callers. The
    // helper throws IllegalStateException when `inTransaction`
    // is false, which on the root driver is always.
    requireTransactionForLocking("readRowForUpdate")
    // Unreachable — the helper above always throws on the root
    // because root.inTransaction == false. The explicit error
    // here is defensive: if a future subclass overrides
    // `inTransaction` to return true on a root-class instance,
    // this still surfaces the impossible call site.
    error(
      "PostgresDriver.readRowForUpdate reached the root-class body despite passing the " +
        "transaction check — root must not advertise inTransaction = true.",
    )
  }

  override val supportsOwnerEdgeSerialization: Boolean
    get() = true

  override fun serializeOwnerEdgeAndRead(table: String, id: Any): Map<String, Any?>? {
    requireTransactionForLocking("serializeOwnerEdgeAndRead")
    error(
      "PostgresDriver.serializeOwnerEdgeAndRead reached the root-class body despite passing " +
        "the transaction check — root must not advertise inTransaction = true.",
    )
  }

  // Postgres expresses targeted upsert-skip via `ON CONFLICT DO NOTHING`,
  // so insertIgnore is supported on the root (auto-commit) driver too —
  // it's a single idempotent statement, not a multi-step lock.
  override val supportsInsertIgnore: Boolean
    get() = true

  // Phase 1 supports the Postgres pgvector codec; other native codecs are
  // not understood (a schema using one is rejected at register).
  override fun supportsNativeStorage(codec: String): Boolean = codec == "postgres.vector"

  override fun supportsTypedJson(): Boolean = true

  override fun supportsAggregates(): Boolean = true

  // Like the other lock primitives, the relationship lock only does
  // useful work inside a transaction (an advisory lock taken in
  // auto-commit releases immediately), so the root driver advertises the
  // capability but rejects the call; callers reach it via the
  // transaction-scoped driver.
  override val supportsRelationshipSerialization: Boolean
    get() = true

  override fun serializeRelationship(key: entkt.runtime.mutation.RelationshipLockKey) {
    requireTransactionForLocking("serializeRelationship")
    error(
      "PostgresDriver.serializeRelationship reached the root-class body despite passing " +
        "the transaction check — root must not advertise inTransaction = true.",
    )
  }

  // ---------- DatabaseDriver exception classification ----------

  /**
   * Recognize serialization failures (`40001`) and deadlocks (`40P01`).
   * The SQLSTATE identifies the conflict, not the transaction outcome: commit
   * handling must separately establish a definitive server rejection.
   */
  override fun classifyConflictException(
    exception: Exception,
  ): entkt.runtime.result.EntDatabaseConflictException? {
    if (exception !is org.postgresql.util.PSQLException) return null
    val state = exception.sqlState
    if (state != "40001" && state != "40P01") return null

    return entkt.runtime.result.EntDatabaseConflictException(
      code = state,
      message = exception.message ?: "database concurrency conflict",
      cause = exception,
    )
  }

  /**
   * Classify a [PSQLException] thrown by one of this driver's
   * mutation statement executions into a state-bearing typed
   * exception. SQLSTATE classes covered:
   *
   *  - `23xxx` (integrity constraint violation): UNIQUE (`23505`),
   *    FOREIGN KEY (`23503`), CHECK (`23514`), NOT NULL (`23502`),
   *    EXCLUSION (`23P01`) — a typed
   *    [entkt.runtime.result.EntConstraintViolationException]
   *    (which hardcodes `NotPersisted`; the failed statement's
   *    effect did not persist) with the SQLSTATE preserved as
   *    `driverCode` and the original exception as the cause. When
   *    the server attached `ServerErrorMessage` metadata (typical
   *    for constraint errors), `constraint` and `field` are
   *    populated from it; otherwise they're `null`.
   *  - `40001` (serialization failure) / `40P01` (deadlock
   *    detected): a typed
   *    [entkt.runtime.result.EntConflictException] (also
   *    `NotPersisted`). Statement-level only: these classifications
   *    describe a failed *statement*, whose effect did not persist.
   *    Read and commit paths use [classifyConflictException] instead;
   *    transaction completion determines its final outcome separately.
   *
   * Anything unrecognized returns `null`; the generated terminal
   * then stores the original exception with its phase-derived
   * state. Read execution never calls this method.
   */
  override fun classifyMutationException(
    exception: Exception,
    entity: String,
    operation: entkt.runtime.result.EntOperation,
  ): entkt.runtime.result.EntMutationException? {
    if (exception !is org.postgresql.util.PSQLException) return null
    val state = exception.sqlState ?: return null
    if (state.startsWith("23")) {
      val server = exception.serverErrorMessage
      return entkt.runtime.result.EntConstraintViolationException(
        entityType = entity,
        operation = operation,
        constraint = server?.constraint,
        field = server?.column,
        driverCode = state,
        message = exception.message ?: "constraint violation",
        cause = exception,
      )
    }
    val conflict = classifyConflictException(exception)
    if (conflict != null) {
      return entkt.runtime.result.EntConflictException(
        entityType = entity,
        operation = operation,
        code = conflict.code,
        message = exception.message ?: "serialization conflict",
        cause = exception,
      )
    }
    return null
  }
}
