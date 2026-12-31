package entkt.runtime.mutation.execution

import entkt.query.EntktInternal
import entkt.query.Op
import entkt.query.Predicate
import entkt.runtime.driver.DatabaseDriver
import entkt.runtime.mutation.EdgeChanges
import entkt.runtime.mutation.PendingEdgeOps
import entkt.runtime.mutation.computeEdgeChanges
import java.util.UUID

/**
 * The link table of one many-to-many edge, seen from the entity that owns the edge. Generated update
 * code holds one per edge and reads and writes the table's rows through it.
 */
@EntktInternal
class LinkTableJunction<ID>(
  private val tableName: String,
  private val sourceColumnName: String,
  private val targetColumnName: String,
  private val hasClientGeneratedUuidId: Boolean,
) {
  /**
   * What [pending] does to the rows of the owner with [ownerId]. The table is read only when
   * [pending] holds a call.
   */
  fun calculateEdgeChanges(driver: DatabaseDriver, ownerId: Any, pending: PendingEdgeOps<ID>): EdgeChanges<ID> {
    if (!pending.hasChanges) {
      return computeEdgeChanges(pending, emptySet())
    }

    val ownerRows = driver.query(
      tableName,
      listOf(Predicate.Leaf<Any>(sourceColumnName, Op.EQ, ownerId)),
      emptyList(),
      null,
      null,
    )
    val linkedTargetIds = LinkedHashSet<ID>()
    for (row in ownerRows) {
      @Suppress("UNCHECKED_CAST")
      linkedTargetIds.add(row[targetColumnName] as ID)
    }

    return computeEdgeChanges(pending, linkedTargetIds)
  }

  /**
   * Inserts a row for each added target and deletes the rows of the removed ones. It tells [writes]
   * when a row was inserted or deleted.
   */
  fun writeEdgeChanges(driver: DatabaseDriver, ownerId: Any, changes: EdgeChanges<ID>, writes: UpdateWriteTracker) {
    for (targetId in changes.added) {
      val insertedRow = driver.insertIgnore(
        tableName,
        buildRowValues(ownerId, targetId),
        conflictColumns = listOf(sourceColumnName, targetColumnName),
      )
      if (insertedRow != null) {
        writes.markWritten()
      }
    }

    if (changes.removed.isEmpty()) {
      return
    }

    val deletedRowCount = driver.deleteMany(
      tableName,
      listOf(
        Predicate.Leaf<Any>(sourceColumnName, Op.EQ, ownerId),
        Predicate.Leaf<Any>(targetColumnName, Op.IN, changes.removed.toList()),
      ),
    )
    if (deletedRowCount > 0) {
      writes.markWritten()
    }
  }

  private fun buildRowValues(ownerId: Any, targetId: ID): Map<String, Any?> {
    if (hasClientGeneratedUuidId) {
      return mapOf("id" to UUID.randomUUID(), sourceColumnName to ownerId, targetColumnName to targetId)
    }

    return mapOf(sourceColumnName to ownerId, targetColumnName to targetId)
  }
}
