package entkt.runtime.mutation

/**
 * Read-only snapshot of pending link-table M2M edge operations for one
 * edge. Hooks receive this through the generated per-entity
 * `${Entity}PendingEdgeOps` aggregator on `${Entity}BeforeUpdateState`,
 * so they can inspect what the caller has staged without seeing the
 * mutator surface itself.
 *
 * Captured **before** the current junction rows are read, so the
 * post-junction-read computed delta is not on this type — it lives on
 * [EdgeChanges], which update privacy and validation items receive.
 *
 * - [requestedSet]: non-null only when the caller invoked `set(ids)`.
 *   The deduplicated final intended set from the latest `set` call.
 *   Mutually exclusive with [requestedAdds] / [requestedRemoves] —
 *   mixed replacement and delta operations on the same edge in one
 *   mutation throw `IllegalStateException` at the call site, so this
 *   type cannot represent the mixed shape.
 * - [requestedAdds]: deduplicated ids the caller passed to `add(...)`.
 *   Present only in delta mode. A validator that wants to reject
 *   `remove(unknownId)` reads [requestedRemoves] for intent regardless
 *   of whether the eventual database effect deletes anything.
 * - [requestedRemoves]: deduplicated ids the caller passed to
 *   `remove(...)`. Same delta-mode semantics as [requestedAdds].
 *
 * **Invariants (generated-code guarantee).** The generated mutator
 * rejects same-id mixed-direction calls (`add(x); remove(x)` and the
 * reverse) at the call site, so when an instance flows through the
 * generated pipeline:
 *
 *  - `requestedSet == null` XOR `requestedAdds + requestedRemoves` is
 *    non-empty (replacement and delta are mutually exclusive).
 *  - `requestedAdds intersect requestedRemoves` is always empty.
 *
 * The data class itself does NOT enforce these invariants in its
 * constructor — instances are immutable value carriers and any caller
 * (including a test) can construct an inconsistent value. Downstream
 * consumers that operate on trusted generated input (`computeEdgeChanges`)
 * assert the invariants explicitly.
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
