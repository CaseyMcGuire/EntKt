@file:OptIn(entkt.query.EntktInternal::class)

package entkt.runtime.query

import entkt.query.EntktInternal
import entkt.runtime.entity.EntEntity
import entkt.runtime.privacy.ViewerContext
import entkt.runtime.query.execution.ReadQueryExecutor
import entkt.runtime.result.ReadResult
import entkt.runtime.result.ReadCollectionResult

/**
 * A query whose terminals lock the rows they read until the transaction ends. Building it does no
 * I/O. Its terminals need a transaction. Privacy rules and edge loads run as for any read, and a
 * denial does not release the locks.
 */
@MustUseReturnValues
class ForUpdateQuery<Viewer : Any, Entity : EntEntity<*>> private constructor(
  private val query: EntityQuery<Entity>,
  private val executor: ReadQueryExecutor<Viewer, Entity>?,
  private val lockMode: QueryLockMode,
) {
  @EntktInternal
  constructor(query: EntityQuery<Entity>, executor: ReadQueryExecutor<Viewer, Entity>?) :
    this(query, executor, QueryLockMode.ForUpdate)

  /**
   * Return a new query that skips rows whose locks cannot be acquired immediately.
   *
   * Performs no I/O and leaves this query unchanged. Terminals still require an active
   * transaction and driver support. Empty results can mean all matching rows are locked;
   * LOAD privacy is unchanged. This does not prevent waits on table-level locks.
   */
  fun skipLocked(): ForUpdateQuery<Viewer, Entity> =
    ForUpdateQuery(query, executor, QueryLockMode.ForUpdateSkipLocked)

  fun all(viewerContext: ViewerContext<Viewer>): ReadCollectionResult<Entity> {
    val boundExecutor = executor
      ?: return ReadCollectionResult.failedForInternalUse(missingExecutionHostException())
    return boundExecutor.readMany(
      viewerContext = viewerContext,
      captureQuery = { query },
      lockMode = lockMode,
    )
  }

  fun firstOrNull(viewerContext: ViewerContext<Viewer>): ReadResult<Entity?> {
    val boundExecutor = executor
      ?: return ReadResult.failedForInternalUse(missingExecutionHostException())
    return boundExecutor.readOne(
      viewerContext = viewerContext,
      captureQuery = { query },
      lockMode = lockMode,
    )
  }

  private fun missingExecutionHostException(): IllegalStateException =
    IllegalStateException("${query.entity.entityName} query requires a client for privacy enforcement")
}
