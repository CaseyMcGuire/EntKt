@file:OptIn(EntktInternal::class)

package entkt.runtime.mutation.execution

import entkt.query.EntktInternal
import entkt.query.Op
import entkt.query.OrderField
import entkt.query.Predicate
import entkt.runtime.driver.DatabaseDriver
import entkt.runtime.driver.NoopDriver
import entkt.runtime.mutation.EdgeChanges
import entkt.runtime.mutation.PendingEdgeOps
import entkt.runtime.query.QueryLockMode
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

class LinkTableJunctionTest {
  private val junction = LinkTableJunction<Long>(
    tableName = "post_tags",
    sourceColumnName = "post_id",
    targetColumnName = "tag_id",
    hasClientGeneratedUuidId = false,
  )

  @Test
  fun `an edge without pending calls has no changes and is not read`() {
    val driver = RecordingDriver()

    val changes = junction.calculateEdgeChanges(driver, ownerId = 7L, pending = PendingEdgeOps())

    assertEquals(EdgeChanges(), changes)
    assertEquals(emptyList(), driver.calls)
  }

  @Test
  fun `pending calls are compared with the owner's rows of the link table`() {
    val driver = RecordingDriver(
      ownerRows = listOf(mapOf("post_id" to 7L, "tag_id" to 1L), mapOf("post_id" to 7L, "tag_id" to 2L)),
    )
    val pending = PendingEdgeOps(requestedAdds = setOf(2L, 3L), requestedRemoves = setOf(1L, 9L))

    val changes = junction.calculateEdgeChanges(driver, ownerId = 7L, pending = pending)

    assertEquals(setOf(3L), changes.added)
    assertEquals(setOf(1L), changes.removed)
    assertEquals(
      listOf<Any>(Query("post_tags", listOf(Predicate.Leaf<Any>("post_id", Op.EQ, 7L)))),
      driver.calls,
    )
  }

  @Test
  fun `added targets are inserted one row each and removed targets deleted in one statement`() {
    val driver = RecordingDriver()
    val writes = CountingWriteTracker()
    val changes = EdgeChanges(added = setOf(3L, 4L), removed = setOf(1L, 2L))

    junction.writeEdgeChanges(driver, ownerId = 7L, changes = changes, writes = writes)

    assertEquals(
      listOf<Any>(
        InsertIgnore("post_tags", mapOf("post_id" to 7L, "tag_id" to 3L), listOf("post_id", "tag_id")),
        InsertIgnore("post_tags", mapOf("post_id" to 7L, "tag_id" to 4L), listOf("post_id", "tag_id")),
        DeleteMany(
          "post_tags",
          listOf(
            Predicate.Leaf<Any>("post_id", Op.EQ, 7L),
            Predicate.Leaf<Any>("tag_id", Op.IN, listOf(1L, 2L)),
          ),
        ),
      ),
      driver.calls,
    )
    assertEquals(3, writes.writtenCount)
  }

  @Test
  fun `a write is reported only when a row was inserted or deleted`() {
    val driver = RecordingDriver(isInsertSkipped = true, deletedRowCount = 0)
    val writes = CountingWriteTracker()
    val changes = EdgeChanges(added = setOf(3L), removed = setOf(1L))

    junction.writeEdgeChanges(driver, ownerId = 7L, changes = changes, writes = writes)

    assertEquals(2, driver.calls.size)
    assertEquals(0, writes.writtenCount)
  }

  @Test
  fun `no changes make no driver call`() {
    val driver = RecordingDriver()
    val writes = CountingWriteTracker()

    junction.writeEdgeChanges(driver, ownerId = 7L, changes = EdgeChanges(), writes = writes)

    assertEquals(emptyList(), driver.calls)
    assertEquals(0, writes.writtenCount)
  }

  @Test
  fun `a link table with a client-generated id gets a random UUID in each inserted row`() {
    val uuidJunction = LinkTableJunction<Long>(
      tableName = "post_tags",
      sourceColumnName = "post_id",
      targetColumnName = "tag_id",
      hasClientGeneratedUuidId = true,
    )
    val driver = RecordingDriver()

    uuidJunction.writeEdgeChanges(driver, 7L, EdgeChanges(added = setOf(3L, 4L)), CountingWriteTracker())

    val inserts = driver.calls.map { assertIs<InsertIgnore>(it) }
    val ids = inserts.map { assertIs<UUID>(it.values["id"]) }
    assertEquals(2, ids.toSet().size)
    assertTrue(inserts.all { it.values.keys == setOf("id", "post_id", "tag_id") })
  }

  private data class Query(val table: String, val predicates: List<Predicate<*>>)

  private data class InsertIgnore(
    val table: String,
    val values: Map<String, Any?>,
    val conflictColumns: List<String>,
  )

  private data class DeleteMany(val table: String, val predicates: List<Predicate<*>>)

  private class CountingWriteTracker : UpdateWriteTracker {
    var writtenCount = 0

    override fun markWritten() {
      writtenCount++
    }
  }

  private class RecordingDriver(
    private val ownerRows: List<Map<String, Any?>> = emptyList(),
    private val isInsertSkipped: Boolean = false,
    private val deletedRowCount: Int = 1,
  ) : DatabaseDriver by NoopDriver {
    val calls = mutableListOf<Any>()

    override fun query(
      table: String,
      predicates: List<Predicate<*>>,
      orderBy: List<OrderField<*>>,
      limit: Int?,
      offset: Int?,
      lockMode: QueryLockMode,
    ): List<Map<String, Any?>> {
      calls.add(Query(table, predicates))
      return ownerRows
    }

    override fun insertIgnore(
      table: String,
      values: Map<String, Any?>,
      conflictColumns: List<String>,
    ): Map<String, Any?>? {
      calls.add(InsertIgnore(table, values, conflictColumns))
      return if (isInsertSkipped) null else values
    }

    override fun deleteMany(table: String, predicates: List<Predicate<*>>): Int {
      calls.add(DeleteMany(table, predicates))
      return deletedRowCount
    }
  }
}
