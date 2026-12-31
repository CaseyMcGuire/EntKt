@file:OptIn(EntktInternal::class)

package entkt.runtime.mutation

import entkt.query.EntktInternal
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class LinkTableEdgeMutatorTest {
  @Test
  fun `a new mutator has no calls`() {
    val mutator = LinkTableEdgeMutator<Long>("tags")

    assertFalse(mutator.hasOpsForInternalUse())
    assertFalse(mutator.hasInsertsForInternalUse())
    assertEquals(PendingEdgeOps(), mutator.snapshotOpsForInternalUse())
  }

  @Test
  fun `adds and removes are reported once each in call order`() {
    val mutator = LinkTableEdgeMutator<Long>("tags")

    mutator.add(2)
    mutator.add(1)
    mutator.add(2)
    mutator.remove(3)

    val pending = mutator.snapshotOpsForInternalUse()
    assertEquals(null, pending.requestedSet)
    assertEquals(listOf(2L, 1L), pending.requestedAdds.toList())
    assertEquals(setOf(3L), pending.requestedRemoves)
    assertTrue(mutator.hasOpsForInternalUse())
    assertTrue(mutator.hasInsertsForInternalUse())
  }

  @Test
  fun `a mutator with only removes can insert nothing`() {
    val mutator = LinkTableEdgeMutator<Long>("tags")

    mutator.remove(3)

    assertTrue(mutator.hasOpsForInternalUse())
    assertFalse(mutator.hasInsertsForInternalUse())
  }

  @Test
  fun `set keeps the ids it was given even when the caller's list changes afterwards`() {
    val mutator = LinkTableEdgeMutator<Long>("tags")
    val ids = mutableListOf(1L, 2L)

    mutator.set(ids)
    ids.add(3L)

    assertEquals(setOf(1L, 2L), mutator.snapshotOpsForInternalUse().requestedSet)
    assertTrue(mutator.hasInsertsForInternalUse())
  }

  @Test
  fun `set with an empty list is a call that replaces the edge with nothing`() {
    val mutator = LinkTableEdgeMutator<Long>("tags")

    mutator.set(emptyList())

    assertTrue(mutator.hasOpsForInternalUse())
    assertEquals(emptySet(), mutator.snapshotOpsForInternalUse().requestedSet)
  }

  @Test
  fun `set cannot be combined with add or remove in either order`() {
    val expectedMessage =
      "edge 'tags': cannot mix replacement (set) and delta (add/remove) operations in one mutation"
    val combinations: List<(LinkTableEdgeMutator<Long>) -> Unit> = listOf(
      { it.set(listOf(1)); it.add(2) },
      { it.set(listOf(1)); it.remove(2) },
      { it.add(1); it.set(listOf(2)) },
      { it.remove(1); it.set(listOf(2)) },
    )

    for (combination in combinations) {
      val failure = assertFailsWith<IllegalStateException> {
        combination(LinkTableEdgeMutator("tags"))
      }

      assertEquals(expectedMessage, failure.message)
    }
  }

  @Test
  fun `one id cannot be both added and removed`() {
    val addAfterRemove = assertFailsWith<IllegalStateException> {
      val mutator = LinkTableEdgeMutator<Long>("tags")
      mutator.remove(1)
      mutator.add(1)
    }
    val removeAfterAdd = assertFailsWith<IllegalStateException> {
      val mutator = LinkTableEdgeMutator<Long>("tags")
      mutator.add(1)
      mutator.remove(1)
    }

    assertEquals(
      "edge 'tags': cannot add(id) after remove(id) for the same id in one mutation",
      addAfterRemove.message,
    )
    assertEquals(
      "edge 'tags': cannot remove(id) after add(id) for the same id in one mutation",
      removeAfterAdd.message,
    )
  }
}
