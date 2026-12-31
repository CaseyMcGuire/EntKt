package entkt.runtime.mutation

import entkt.query.EntktInternal

/**
 * Collects what one update asks to do to one link-table many-to-many edge: `add(id)`, `remove(id)`
 * or `set(ids)`. A generated update draft has one per edge.
 *
 * An edge cannot be both replaced and changed in one mutation, and one id cannot be both added and
 * removed. The call that would break either rule throws [IllegalStateException].
 */
public class LinkTableEdgeMutator<ID> @EntktInternal constructor(private val edgeName: String) {
  private var requestedSet: List<ID>? = null
  private val requestedAdds: MutableList<ID> = mutableListOf()
  private val requestedRemoves: MutableList<ID> = mutableListOf()

  public fun add(id: ID) {
    if (requestedSet != null) {
      throw IllegalStateException(mixedReplacementAndDeltaMessage())
    }
    if (requestedRemoves.contains(id)) {
      throw IllegalStateException(
        "edge '$edgeName': cannot add(id) after remove(id) for the same id in one mutation",
      )
    }

    requestedAdds.add(id)
  }

  public fun remove(id: ID) {
    if (requestedSet != null) {
      throw IllegalStateException(mixedReplacementAndDeltaMessage())
    }
    if (requestedAdds.contains(id)) {
      throw IllegalStateException(
        "edge '$edgeName': cannot remove(id) after add(id) for the same id in one mutation",
      )
    }

    requestedRemoves.add(id)
  }

  public fun set(ids: List<ID>) {
    if (requestedAdds.isNotEmpty() || requestedRemoves.isNotEmpty()) {
      throw IllegalStateException(mixedReplacementAndDeltaMessage())
    }

    // Copied, so that changing the caller's list before `save()` does not change what is saved.
    requestedSet = ids.toList()
  }

  /** Whether any call was made on this edge. */
  @EntktInternal
  public fun hasOpsForInternalUse(): Boolean =
    requestedSet != null || requestedAdds.isNotEmpty() || requestedRemoves.isNotEmpty()

  /** Whether a call was made that can insert a link-table row: `add` or `set`. */
  @EntktInternal
  public fun hasInsertsForInternalUse(): Boolean = requestedSet != null || requestedAdds.isNotEmpty()

  /** The calls made so far, as the value that hooks and rules read. */
  @EntktInternal
  public fun snapshotOpsForInternalUse(): PendingEdgeOps<ID> = PendingEdgeOps(
    requestedSet = requestedSet?.let { immutableSetSnapshotForInternalUse(it) },
    requestedAdds = immutableSetSnapshotForInternalUse(requestedAdds),
    requestedRemoves = immutableSetSnapshotForInternalUse(requestedRemoves),
  )

  private fun mixedReplacementAndDeltaMessage(): String =
    "edge '$edgeName': cannot mix replacement (set) and delta (add/remove) operations in one mutation"
}
