package entkt.runtime.mutation

/**
 * What the caller asked one save to do to one link-table many-to-many edge. Before-update hooks
 * receive it. It is captured before the link table is read, so the resulting changes are on
 * [EdgeChanges].
 *
 * [requestedSet] is non-null only after `set(ids)`, and then the other two are empty: an edge
 * cannot be both replaced and changed in one mutation. [requestedAdds] and [requestedRemoves] are
 * the ids passed to `add` and `remove`, and never share an id. The generated mutator enforces both
 * rules; this class does not check them.
 */
public data class PendingEdgeOps<ID>(
  val requestedSet: Set<ID>? = null,
  val requestedAdds: Set<ID> = emptySet(),
  val requestedRemoves: Set<ID> = emptySet(),
) {
  /** `true` when the caller invoked `set(...)` (replacement mode). */
  val hasReplacement: Boolean get() = requestedSet != null

  /**
   * `true` when any intent field is non-empty — shorthand for "the
   * caller staged at least one operation on this edge in this
   * mutation."
   */
  val hasChanges: Boolean get() =
    requestedSet != null || requestedAdds.isNotEmpty() || requestedRemoves.isNotEmpty()
}
