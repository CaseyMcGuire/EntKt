package entkt.runtime.driver
import entkt.runtime.result.EntDatabaseConflictException
import entkt.runtime.result.EntMutationException
import entkt.runtime.result.EntOperation
import entkt.runtime.mutation.RelationshipLockKey
import entkt.runtime.mutation.UnsupportedDriverCapabilityException
import entkt.runtime.query.AggregateResultRow
import entkt.runtime.query.AggregateFunction
import entkt.runtime.query.QueryLockMode

import entkt.query.OrderField
import entkt.query.Op
import entkt.query.Predicate

/**
 * What a generated client talks to. Generated repositories send every read and write through it,
 * so swapping the driver changes no call site.
 *
 * A driver knows the schemas but not the generated entity classes: a row goes in and comes out as
 * a map from column name to value. Every entity's [EntitySchema] is registered before the first
 * read or write, so the driver knows each table's columns, id strategy and edges.
 */
interface DatabaseDriver {
  /**
   * Registers the complete set of entities the driver will serve. The generated client calls it
   * once before it builds any repository.
   *
   * It must do no I/O when every schema is already registered and unchanged: a client also
   * registers its schemas when it is built inside an open transaction. A driver that creates tables
   * must create every table before any constraint between tables, since two entities may reference
   * each other.
   *
   * It has no default on purpose. A default that called [register] one schema at a time would lose
   * the batch in a driver that wraps another.
   */
  fun registerAll(schemas: List<EntitySchema>)

  /**
   * Registers one entity. Registering the same schema again does nothing; registering a different
   * schema for the same table fails. Prefer [registerAll].
   */
  fun register(schema: EntitySchema)

  /** Whether required inverse to-one constraints can be enforced at commit. */
  val supportsRequiredOneConstraints: Boolean get() = false

  /**
   * Registration implementations call this before materializing a schema.
   * Repositories also check it so unsupported drivers cannot silently accept
   * the generated required-relationship contract.
   */
  fun checkRequiredOneConstraintsSupported(schema: EntitySchema) {
    if (schema.requiredOneConstraints.isNotEmpty() && !supportsRequiredOneConstraints) {
      throw UnsupportedDriverCapabilityException(
        "${schema.tableName} declares hasOne().required(), but ${this::class.simpleName} " +
          "does not support required to-one constraints at transaction commit",
      )
    }
  }

  /**
   * Return the registered primary-key column for [table].
   *
   * Implementations must reject an unregistered table. This small metadata
   * lookup lets default driver operations validate an ID-scoped request
   * without trusting a raw column name supplied by a low-level caller.
   */
  fun registeredIdColumn(table: String): String

  /**
   * A copy of one typed JSON [value] that shares nothing with the original, made with the mapper the
   * driver uses for [table].[column]. Generated code calls it so that a pending write does not
   * change when the caller changes its object. Null stays null. A driver that supports typed JSON
   * must override it; the default throws.
   */
  fun <T> copyJsonValue(table: String, column: String, value: T): T =
    if (value == null) {
      value
    } else {
      throw UnsupportedDriverCapabilityException(
        "driver ${this::class.simpleName} cannot copy typed JSON values for lifecycle snapshots",
      )
    }

  /**
   * Whether the driver can store the native [codec], such as `postgres.vector`. Generated
   * repositories check it at registration for every native column and fail with
   * [UnsupportedDriverCapabilityException] when it is false.
   */
  fun supportsNativeStorage(codec: String): Boolean = false

  /**
   * Reject a schema whose native-storage columns use a codec this driver
   * doesn't [supportsNativeStorage]. DatabaseDriver `register` implementations call
   * this so an incompatible schema fails at `EntClient` construction (the
   * generated repo registers in its `init`) rather than at first read/write.
   */
  fun checkNativeStorageSupported(schema: EntitySchema) {
    for (col in schema.columns) {
      val storage = col.storage
      if (storage is entkt.schema.ColumnStorage.Native && !supportsNativeStorage(storage.codec)) {
        throw UnsupportedDriverCapabilityException(
          "${schema.tableName}.${col.name} uses ${storage.dialect} ${storage.sqlType}, but " +
            "${this::class.simpleName} does not support codec '${storage.codec}'",
        )
      }
    }
  }

  fun supportsTypedJson(): Boolean = false

  /**
   * Fails at registration when a JSON column is declared on a driver without [supportsTypedJson],
   * when a JSON column has no [ColumnMetadata.jsonMetadata], or when another column has some.
   */
  fun checkTypedJsonSupported(schema: EntitySchema) {
    for (col in schema.columns) {
      val isJson = col.fieldType == entkt.schema.FieldType.JSON
      if (isJson && !supportsTypedJson()) {
        throw UnsupportedDriverCapabilityException(
          "${schema.tableName}.${col.name} is a typed JSON column, but " +
            "${this::class.simpleName} does not support typed JSON storage",
        )
      }
      if (isJson && col.jsonMetadata == null) {
        throw IllegalStateException(
          "${schema.tableName}.${col.name} is a JSON column but has no JsonColumnMetadata; " +
            "register the generated schema (codegen attaches it) or supply JsonColumnMetadata",
        )
      }
      if (!isJson && col.jsonMetadata != null) {
        throw IllegalStateException(
          "${schema.tableName}.${col.name} carries JsonColumnMetadata but is not a JSON column",
        )
      }
    }
  }

  /**
   * Insert a row. The map's keys are snake_case column names; the id
   * column may be absent (driver mints one) or present (driver
   * stores as-is). Returns the persisted row, including the assigned
   * id, so the caller can hand it to `fromRow`.
   */
  fun insert(table: String, values: Map<String, Any?>): Map<String, Any?>

  val supportsInsertIgnore: Boolean
    get() = false

  /**
   * Inserts a row, or does nothing when the row would violate the unique constraint over exactly
   * [conflictColumns]. Returns the inserted row, or null when it was skipped. A violation of any
   * other constraint still throws. Link-table writes use it so that adding an existing pair is not
   * an error. A driver without it leaves [supportsInsertIgnore] false; the default throws.
   */
  fun insertIgnore(
    table: String,
    values: Map<String, Any?>,
    conflictColumns: List<String>,
  ): Map<String, Any?>? =
    throw UnsupportedOperationException(
      "DatabaseDriver ${this::class.simpleName} does not support insertIgnore; " +
        "check supportsInsertIgnore before calling.",
    )

  /**
   * Update a row by id. Returns the new row state on success, or
   * `null` if no row exists with that id. Generated update saves
   * report that as `MutationResult.Failed(EntTargetAbsentException)`.
   */
  fun update(table: String, id: Any, values: Map<String, Any?>): Map<String, Any?>?

  fun byId(table: String, id: Any): Map<String, Any?>?

  /**
   * Fails when the driver cannot bind [minimumParameters] parameters in one statement for a read of
   * [table]. A driver with no limit implements it as a no-op.
   *
   * Generated reads call it with the summed sizes of their `IN` lists (see [minimumBindParameters])
   * before they copy those lists, so a list that is too long is rejected without being read. It has
   * no default on purpose: a wrapping driver that inherited a no-op would switch the check off.
   */
  fun requireBindCapacity(minimumParameters: Long, table: String)

  /**
   * Runs a query. The predicates are combined with AND; `orderBy`, then `offset` and `limit`, apply
   * after filtering.
   *
   * [lockMode] locks rows of the root table until the transaction ends. Locking needs
   * [supportsQueryForUpdate] and an open transaction; [QueryLockMode.ForUpdateSkipLocked] also needs
   * [supportsQuerySkipLocked] and leaves out rows it cannot lock at once. A driver must reject
   * locking it cannot do before it runs any SQL, and must never run the read unlocked.
   */
  fun query(
    table: String,
    predicates: List<Predicate<*>>,
    orderBy: List<OrderField<*>>,
    limit: Int?,
    offset: Int?,
    lockMode: QueryLockMode = QueryLockMode.None,
  ): List<Map<String, Any?>>

  /** Query-level root-row locking support, distinct from the by-id mutation lock primitive. */
  val supportsQueryForUpdate: Boolean
    get() = false

  /** Skipping unavailable root-row locks during a query; requires [supportsQueryForUpdate] too. */
  val supportsQuerySkipLocked: Boolean
    get() = false

  /**
   * Whether this driver can apply per-parent windows in [queryDirectToMany].
   *
   * Decorators must forward both methods together so the runtime selects the
   * strategy supported by the underlying driver.
   */
  fun directToManyWindowCapability(): DirectToManyWindowCapability

  /**
   * Fetch related rows with each parent's window applied in storage. The runtime calls
   * this only for [DirectToManyWindowCapability.NATIVE]. A driver that reports
   * [DirectToManyWindowCapability.EMULATED] can throw here.
   *
   * - Match [DirectToManyQuery.targetForeignKey] against [DirectToManyQuery.sourceKeys]
   *   as a set. The runtime budgets one bind for the parent keys. Apply all
   *   [DirectToManyQuery.targetPredicates] before ranking the matching rows.
   * - Return the rows within each parent's window in global [DirectToManyQuery.effectiveOrder],
   *   with the decoded foreign key in [RelatedRow.sourceKey]. Compute window bounds in
   *   `Long` or wider.
   * - Keep internal ranking columns out of returned rows and their names distinct from
   *   registered column names.
   * - Use one snapshot across all reads for this query. Check the full bind count
   *   before performing any I/O.
   */
  @entkt.query.EntktInternal
  fun queryDirectToMany(query: DirectToManyQuery): RelatedRows

  /**
   * Count rows matching [predicates]. Predicates are AND-ed together,
   * same as [query]. Returns zero for an empty or unmatched table.
   */
  fun count(table: String, predicates: List<Predicate<*>>): Long

  /**
   * Return true if at least one row matches [predicates]. Semantically
   * equivalent to `count(...) > 0` but drivers can short-circuit.
   */
  fun exists(table: String, predicates: List<Predicate<*>>): Boolean

  fun supportsAggregates(): Boolean = false

  /**
   * Computes one aggregate [function] over the rows that match [predicates], optionally per value of
   * [groupBy]. [column] is null only for `COUNT(*)`. It returns one row when ungrouped, with a null
   * key, and one per key when grouped.
   *
   * A driver must check [column] and [groupBy] against the registered schema before it writes SQL.
   * The default throws; a driver that reports [supportsAggregates] overrides it.
   */
  fun aggregate(
    table: String,
    function: AggregateFunction,
    column: String?,
    predicates: List<Predicate<*>>,
    groupBy: String? = null,
  ): List<AggregateResultRow> =
    throw UnsupportedDriverCapabilityException(
      "driver ${this::class.simpleName} does not support aggregate queries",
    )

  /** Returns true if a row was actually removed. */
  fun delete(table: String, id: Any): Boolean

  /**
   * Inserts several rows. It returns one persisted row per input, in the order of [values], each
   * with its id; an empty input returns an empty list.
   *
   * A driver must pair each returned row with its input by something certain, such as the id, and
   * never by the order in which the database happens to return rows. It may use several statements,
   * but inside a transaction it must keep them all in that transaction and must not commit.
   *
   * It runs no hooks or rules. Generated `createMany` runs them over the whole batch before it calls
   * this once.
   */
  fun insertMany(table: String, values: List<Map<String, Any?>>): List<Map<String, Any?>>

  /**
   * Sets the same [values] on every row that matches [predicates], combined with AND, and returns
   * how many rows changed. It runs no hooks or rules, and no generated repository method calls it.
   */
  fun updateMany(table: String, values: Map<String, Any?>, predicates: List<Predicate<*>>): Int

  /**
   * Deletes every row that matches [predicates], combined with AND, and returns how many. It runs no
   * hooks or rules. Generated repositories use [deleteManyByIds].
   */
  fun deleteMany(table: String, predicates: List<Predicate<*>>): Int

  /**
   * Deletes the rows with these [ids] that still match [predicates], and returns the ids it removed,
   * in no particular order and each at most once. [idColumn] must be the table's registered id
   * column. An empty list deletes nothing.
   *
   * The default calls [deleteMany] once per id; a driver can override it with one statement. Every
   * statement must stay in the surrounding transaction and must not commit.
   */
  fun deleteManyByIds(
    table: String,
    idColumn: String,
    ids: List<Any>,
    predicates: List<Predicate<*>>,
  ): List<Any> {
    if (ids.isEmpty()) return emptyList()
    val registeredIdColumn = registeredIdColumn(table)
    require(idColumn == registeredIdColumn) {
      "deleteManyByIds for '$table' requires its registered ID column " +
        "'$registeredIdColumn', got '$idColumn'"
    }

    val deleted = mutableListOf<Any>()
    for (id in ids.distinct()) {
      val idPredicate = Predicate.Leaf<Any>(idColumn, Op.EQ, id)
      val count = deleteMany(table, predicates + idPredicate)
      check(count in 0..1) {
        "ID-scoped deleteMany for '$table.$idColumn' affected $count rows for ID '$id'"
      }
      if (count == 1) deleted += id
    }
    return deleted
  }

  /**
   * Runs [block] inside a transaction and reports the outcome. The block receives a driver bound
   * to the transaction's single connection; that driver throws once the block has returned.
   * Calling this on a driver that is already transactional throws
   * [entkt.runtime.result.NestedTransactionUnsupportedException] before any transaction I/O.
   *
   * A null [isolation] keeps the connection's configured level. An explicit level must be applied
   * before the block runs. A level the driver does not support throws
   * [UnsupportedDriverCapabilityException] before any transaction I/O; a driver must not ignore or
   * substitute a level, and a decorator must forward it unchanged. A connection setting changed
   * for the transaction must be restored before the connection is reused, and a connection that
   * cannot be restored must not be reused with those settings.
   *
   * The outcome:
   * - [DriverTransactionResult.Success] only after the commit is confirmed. A cleanup failure
   *   after that must not change the outcome.
   * - The block throws an [Exception]: `Failed(exception, NotCommitted)` when the rollback is
   *   confirmed, `Failed(exception, OutcomeUnknown)` when the rollback fails, with that failure
   *   suppressed on the exception.
   * - The commit fails: `NotCommitted` when the database definitively rejected it, even if cleanup
   *   then fails; otherwise `OutcomeUnknown`, even if a later rollback succeeds, because the commit
   *   may already have taken effect.
   * - A `CancellationException` before commit is rethrown only after the rollback is confirmed. At
   *   commit, or with an unconfirmed rollback, it is `Failed(cancellation, OutcomeUnknown)`.
   * - A JVM `Error` is rolled back and rethrown: `Failed` holds only [Exception]s.
   */
  fun <T> withTransaction(
    isolation: IsolationLevel? = null,
    block: (DatabaseDriver) -> T,
  ): DriverTransactionResult<T>

  /**
   * True when this [DatabaseDriver] is the transaction-scoped driver passed
   * inside [withTransaction]. False on a normal client-level driver.
   * Generated saves use this at save-start to enforce a configured
   * [entkt.runtime.mutation.TransactionRequirement] (transaction locking) without having
   * to thread a separate flag through every layer.
   */
  val inTransaction: Boolean
    get() = false

  // ---------- Locking ----------
  //
  // `UpdateConsistency.Pessimistic` needs a lock on the owner row that blocks every other update and
  // delete: `readRowForUpdate`. Link-table saves only need to wait for each other, which the weaker
  // `serializeOwnerEdgeAndRead` gives on a driver without row locks. A save rejects a combination
  // the driver cannot do before it runs anything.

  /**
   * Whether the driver can lock a row so that no other transaction can update or delete it until
   * this one ends, as `SELECT ... FOR UPDATE` does. `UpdateConsistency.Pessimistic` needs it.
   *
   * It describes the driver, not this instance at this moment: a driver may report true outside a
   * transaction and still throw from [readRowForUpdate] there. Check [inTransaction] before calling.
   */
  val supportsReadRowForUpdate: Boolean
    get() = false

  /**
   * Locks the row with this id and returns it, or null when there is none. The lock holds until the
   * transaction ends.
   *
   * A driver that overrides this must reject a call outside a transaction, where the lock would be
   * released at once; [requireTransactionForLocking] does that. A driver that cannot lock leaves
   * [supportsReadRowForUpdate] false; the default throws.
   */
  fun readRowForUpdate(table: String, id: Any): Map<String, Any?>? =
    throw UnsupportedOperationException(
      "DatabaseDriver ${this::class.simpleName} does not support readRowForUpdate; " +
        "check supportsReadRowForUpdate before calling.",
    )

  /**
   * Whether the driver can make callers that ask for the same owner row wait for each other, and
   * return that row. Link-table saves need no more than this. It is not enough for
   * `UpdateConsistency.Pessimistic`: it does not block an ordinary update or delete.
   *
   * Like [supportsReadRowForUpdate], it describes the driver and not this instance at this moment.
   */
  val supportsOwnerEdgeSerialization: Boolean
    get() = false

  /**
   * Makes this call wait for any other that holds the same owner row `(table, id)`, then returns
   * the row, or null when there is none. The hold lasts until the transaction ends.
   *
   * A driver that overrides this must reject a call outside a transaction. It coordinates saves
   * that share an owner, not writes from the other side of the same link table; that is what
   * [serializeRelationship] is for. A driver without it leaves [supportsOwnerEdgeSerialization]
   * false; the default throws.
   */
  fun serializeOwnerEdgeAndRead(table: String, id: Any): Map<String, Any?>? =
    throw UnsupportedOperationException(
      "DatabaseDriver ${this::class.simpleName} does not support serializeOwnerEdgeAndRead; " +
        "check supportsOwnerEdgeSerialization before calling.",
    )

  val supportsRelationshipSerialization: Boolean
    get() = false

  /**
   * Makes this call wait for any other that holds the same [RelationshipLockKey], which names a link
   * table and a pair of rows whichever side the write comes from. It reads nothing. The hold lasts
   * until the transaction ends, and protects only against writers that also take it.
   *
   * A driver that overrides this must reject a call outside a transaction. A driver without it
   * leaves [supportsRelationshipSerialization] false; the default throws.
   */
  fun serializeRelationship(key: RelationshipLockKey): Unit =
    throw UnsupportedOperationException(
      "DatabaseDriver ${this::class.simpleName} does not support serializeRelationship; " +
        "check supportsRelationshipSerialization before calling.",
    )

  /**
   * Throws [IllegalStateException] when the driver is not in a transaction. A locking method calls
   * it first:
   *
   * ```kotlin
   * override fun readRowForUpdate(table: String, id: Any): Map<String, Any?>? {
   *     requireTransactionForLocking("readRowForUpdate")
   *     // ... do the locking read
   * }
   * ```
   */
  fun requireTransactionForLocking(method: String) {
    check(inTransaction) {
      "DatabaseDriver.$method requires a transaction-scoped driver — call inside withTransaction. " +
        "Calling on a non-transactional driver would release the lock immediately " +
        "(in auto-commit) or have no transaction boundary to bind to."
    }
  }

  /**
   * The conflict that a database exception stands for, with [exception] as its cause, or null when
   * the driver does not recognize one. It does no I/O and says nothing about whether a transaction
   * committed. Call it only around database operations, and do not search an exception's causes.
   */
  fun classifyConflictException(exception: Exception): EntDatabaseConflictException? = null

  /**
   * The mutation failure that an exception from a write stands for, or null when the driver does
   * not recognize it. The returned exception's `writeState` says what was persisted. After null, the
   * caller keeps the original exception and treats the outcome as unknown.
   *
   * A driver should return [entkt.runtime.result.EntConstraintViolationException] for a recognized
   * constraint violation, [entkt.runtime.result.EntConflictException] for a recognized conflict of
   * one statement, and [entkt.runtime.result.EntUnexpectedMutationException] for any other failure
   * whose outcome it knows. Reads use [classifyConflictException].
   */
  fun classifyMutationException(
    exception: Exception,
    entity: String,
    operation: EntOperation,
  ): EntMutationException? = null
}

/**
 * A lower bound on the parameters a list of predicates needs: the summed sizes of its `IN` and
 * `NOT_IN` lists. Everything else counts as zero, so a query this puts over a driver's limit
 * cannot run. It reads only sizes. Generated code calls it with
 * [DatabaseDriver.requireBindCapacity].
 */
@entkt.query.EntktInternal
public fun minimumBindParameters(predicates: List<Predicate<*>>): Long =
  predicates.sumOf { minimumBindParameters(it) }

// The shaped-traversal branches read @EntktInternal predicate members;
// this walk is itself framework plumbing for the generated call sites.
@OptIn(entkt.query.EntktInternal::class)
private fun minimumBindParameters(predicate: Predicate<*>): Long = when (predicate) {
  is Predicate.Leaf ->
    if ((predicate.op == Op.IN || predicate.op == Op.NOT_IN) && predicate.value is Collection<*>) {
      (predicate.value as Collection<*>).size.toLong()
    } else {
      0L
    }
  is Predicate.And -> minimumBindParameters(predicate.left) + minimumBindParameters(predicate.right)
  is Predicate.Or -> minimumBindParameters(predicate.left) + minimumBindParameters(predicate.right)
  is Predicate.HasEdge -> 0L
  is Predicate.HasEdgeWith<*, *> -> minimumBindParameters(predicate.inner)
  is Predicate.HasM2MEdgeFrom<*, *> -> predicate.sourceFilter?.let { minimumBindParameters(it) } ?: 0L
  is Predicate.HasEdgeFromShape<*, *> -> minimumBindParameters(predicate.source.predicates)
  is Predicate.HasM2MEdgeFromShape<*, *> -> minimumBindParameters(predicate.source.predicates)
}
