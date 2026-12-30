@file:OptIn(entkt.query.EntktInternal::class)

package entkt.postgres

import entkt.query.OrderField
import entkt.query.Predicate
import entkt.runtime.query.AggregateFunction
import entkt.runtime.query.AggregateResultRow
import entkt.runtime.query.QueryLockMode
import entkt.runtime.driver.DatabaseDriver
import entkt.runtime.driver.DriverTransactionResult
import entkt.runtime.driver.EntitySchema
import entkt.runtime.driver.IsolationLevel
import entkt.runtime.driver.JsonColumnCodec
import entkt.runtime.driver.KotlinxJsonCodec
import entkt.runtime.result.TransactionFailureState
import entkt.runtime.result.TransactionExecutionGuard
import java.util.concurrent.ConcurrentHashMap
import javax.sql.DataSource

/**
 * A [DatabaseDriver] for PostgreSQL over a JDBC [DataSource]. Each operation borrows one pooled
 * connection, runs one statement through [PostgresOperations] and returns the connection.
 * [withTransaction] pins one connection to a [PostgresTransactionalDriver] instead; while it runs,
 * calls through this root driver on the same thread are rejected.
 *
 * [registerAll] only records the schemas unless [autoDdl] is true; then [PostgresAutoDdl] also
 * creates the tables, indexes and foreign keys.
 */
class PostgresDriver(
  private val dataSource: DataSource,
  private val autoDdl: Boolean = false,
  /**
   * The codec for typed JSON columns. Its id must match the `jsonMapper` the schema code was
   * generated with; [register] checks that.
   */
  private val jsonCodec: JsonColumnCodec = KotlinxJsonCodec(),
) : DatabaseDriver {

  private val schemas: MutableMap<String, EntitySchema> = ConcurrentHashMap()
  private val postgresAutoDdl = PostgresAutoDdl(dataSource)
  private val ops = PostgresOperations(schemas, PostgresValueCodec(jsonCodec))
  private val transactionExecutionGuard = TransactionExecutionGuard()

  /** Held while [registerAll] validates, runs DDL and caches, so two batches cannot create one table twice. */
  private val registrationLock = Any()

  override fun registeredIdColumn(table: String): String =
    schemas[table]?.idColumnName ?: error("Unregistered table: $table")

  override fun <T> copyJsonValue(table: String, column: String, value: T): T =
    ops.copyJsonValue(table, column, value)

  /**
   * Borrows a pooled connection for [block] and releases it without letting a release failure
   * replace the outcome. `use { }` would not do: it throws when `close()` fails, after an
   * autocommit write is already durable, and a caller that retried would apply the write twice.
   * A connection that arrives with `autoCommit = false` is rejected, because nothing would commit
   * its writes.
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
   * Registers one schema. Under auto-DDL its foreign keys resolve only when their target tables
   * already exist; register schemas that reference each other together, through [registerAll].
   */
  override fun register(schema: EntitySchema) = registerAll(listOf(schema))

  /**
   * Registers a batch of schemas. Returns at once, without touching the database or the lock, when
   * every schema is already registered: a generated client registers its schemas each time it is
   * built, including inside an open transaction. Otherwise it validates every new schema, runs
   * auto-DDL when [autoDdl] is set, and caches the schemas only after all of that succeeded, so a
   * failed batch can be retried.
   */
  override fun registerAll(schemas: List<EntitySchema>) {
    // Outside the lock and without I/O: this runs every time a generated client is built.
    if (schemas.all { alreadyRegistered(it) }) return
    transactionExecutionGuard.checkClientOperation(null)

    // One batch at a time from here. The DDL runs before the cache write, so two batches could
    // otherwise both find a table missing and both create it. The lock covers this driver only.
    synchronized(registrationLock) {
      // A batch that ran while this one waited may have registered some of these.
      val fresh = LinkedHashMap<String, EntitySchema>()
      for (schema in schemas) {
        val existing = this.schemas[schema.tableName] ?: fresh[schema.tableName]
        if (existing != null) checkSchemaMatches(existing, schema) else fresh[schema.tableName] = schema
      }
      if (fresh.isEmpty()) return

      // Before anything is created, so a bad schema late in the batch leaves nothing half done.
      for (schema in fresh.values) validateSchema(schema)

      if (autoDdl) {
        // Rendering rejects an invalid action, so it comes before any table is created.
        val foreignKeysPerSchema = postgresAutoDdl.renderForeignKeys(fresh.values)

        // A pre-existing table that differs from its schema fails here.
        postgresAutoDdl.checkExistingTableBodies(fresh.values)

        // Every table first, then the foreign keys between them.
        withConnection { conn ->
          postgresAutoDdl.createTablesThenForeignKeys(conn, fresh.values, foreignKeysPerSchema)
        }
      }

      // Only after the DDL succeeded, so a failed batch can be retried.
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

  /** Rejects a schema this driver cannot serve, before anything is created or cached. */
  private fun validateSchema(schema: EntitySchema) {
    checkNativeStorageSupported(schema)
    checkRequiredOneConstraintsSupported(schema)
    checkTypedJsonSupported(schema)

    // A column generated for another JSON mapper than the configured codec fails here, not at first read.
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
   * Fails when [incoming] claims a table name that a different schema already holds. The comparison
   * is structural, so two generated clients built from the same schema set both register.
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
   * Runs [block] against a driver pinned to one connection, inside one transaction, and reports the
   * outcome as the [DatabaseDriver.withTransaction] contract defines it. A commit that the server
   * rejects with a conflict or a constraint error is `NotCommitted`; any other commit failure is
   * `OutcomeUnknown`, even when the rollback that follows succeeds.
   *
   * A failure while cleaning up (rollback, restoring `autoCommit`, `close()`) never replaces that
   * outcome. It is attached to the outcome's exception as suppressed, or dropped after a commit
   * that succeeded, where reporting it would invite a retry of work already applied.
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
    // The exception the caller will observe. Cleanup failures are attached to it.
    var attachTo: Throwable? = null
    // Whether commit or rollback completed on the connection; see [releaseConnection].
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
      // A block that swallowed a failed statement's error leaves the transaction aborted, and its
      // COMMIT would roll back while reporting success. Report the aborted state as a failure.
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

        // A recognized server rejection proves that nothing was committed. Any other failure leaves
        // the outcome unknown, even when this rollback succeeds.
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
   * Sets the isolation level for this transaction only; the pooled session's default is untouched.
   * It must run before the transaction's first query. Null leaves the configured default.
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

  /** Releases [conn]. A failure is attached to [propagating] as suppressed, never thrown; see [withTransaction]. */
  private fun releaseConnection(
    conn: java.sql.Connection,
    propagating: Throwable?,
    transactionResolved: Boolean,
  ) {
    restoreAutoCommit(conn, propagating, transactionResolved)
    // A separate statement: a failed restore must not skip close() and leak the connection.
    closeAttributingFailure(conn, propagating)
  }

  // ---------- Locking capabilities ----------
  //
  // The root driver advertises the lock capabilities but rejects the calls: a lock taken in
  // autocommit is released when its statement ends. Callers lock through the driver that
  // [withTransaction] hands to its block.

  override val supportsReadRowForUpdate: Boolean
    get() = true

  override fun readRowForUpdate(table: String, id: Any): Map<String, Any?>? {
    // Always throws here: the root driver is never in a transaction.
    requireTransactionForLocking("readRowForUpdate")
    // Unreachable unless a subclass reports inTransaction = true on a root driver.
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

  // One `ON CONFLICT DO NOTHING` statement, so it works in autocommit too.
  override val supportsInsertIgnore: Boolean
    get() = true

  // The only native codec so far; a schema that uses another is rejected at registration.
  override fun supportsNativeStorage(codec: String): Boolean = codec == "postgres.vector"

  override fun supportsTypedJson(): Boolean = true

  override fun supportsAggregates(): Boolean = true

  // Advertised but rejected on the root driver, like the row locks above.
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
   * Turns the [PSQLException] of a failed mutation statement into a typed exception: an integrity
   * violation (SQLSTATE class `23`) into [entkt.runtime.result.EntConstraintViolationException],
   * with the constraint and column when the server reported them, and a serialization failure or
   * deadlock into [entkt.runtime.result.EntConflictException]. Anything else is null. Both describe
   * a statement whose effect did not persist; the outcome of a commit is decided in
   * [withTransaction].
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
