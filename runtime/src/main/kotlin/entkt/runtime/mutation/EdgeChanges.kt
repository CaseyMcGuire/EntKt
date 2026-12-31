package entkt.runtime.mutation

/**
 * The full view of one link-table M2M edge's changes for one save:
 * the caller's intent (the literal call log, identical to
 * the [PendingEdgeOps] surface seen in before hooks) plus the computed
 * database delta. Update privacy and validation items receive this through the
 * generated per-entity `${Entity}EdgeChangesView` sidecar.
 *
 * - [requestedSet] / [requestedAdds] / [requestedRemoves]: caller
 *   intent. Same semantics, dedup rules, and disjoint-by-construction
 *   invariants as [PendingEdgeOps] (same-id mixed-direction rejected
 *   at the mutator call site). A validator that wants to reject
 *   `remove(unknownId)` reads [requestedRemoves] for intent regardless
 *   of whether [removed] ends up empty.
 * - [added]: target ids that will be inserted into the junction
 *   table — the deduplicated database delta, computed against the
 *   current junction rows.
 * - [removed]: target ids that will be deleted from the junction
 *   table — the deduplicated database delta.
 *
 * In replacement mode (`set(...)` called) [requestedSet] is non-null
 * and [requestedAdds] / [requestedRemoves] are empty; [added] and
 * [removed] are computed against the current junction rows.
 *
 * In delta mode (`add(...)` / `remove(...)` calls) [requestedSet] is
 * null; [requestedAdds] and [requestedRemoves] reflect the literal
 * calls and are disjoint by construction, so [added] and [removed]
 * are straight set algebra (`requestedAdds - current` and
 * `requestedRemoves ∩ current` respectively) — no cancellation logic.
 *
 * Same invariant-enforcement note as [PendingEdgeOps]: the data class
 * doesn't validate its constructor; trusted-input consumers
 * ([computeEdgeChanges]) assert the invariants explicitly.
 */
public data class EdgeChanges<ID>(
  val requestedSet: Set<ID>? = null,
  val requestedAdds: Set<ID> = emptySet(),
  val requestedRemoves: Set<ID> = emptySet(),
  val added: Set<ID> = emptySet(),
  val removed: Set<ID> = emptySet(),
) {
  val hasReplacement: Boolean get() = requestedSet != null

  val hasChanges: Boolean get() =
    requestedSet != null || requestedAdds.isNotEmpty() || requestedRemoves.isNotEmpty()

  /** `true` when the save will issue at least one junction-row write. */
  val hasDatabaseEffect: Boolean get() = added.isNotEmpty() || removed.isNotEmpty()
}
