package entkt.runtime.mutation

import entkt.query.EntktInternal
import java.util.Collections

/**
 * Return an encounter-ordered, detached set whose mutator methods fail.
 * Kotlin's `Set` is only a read-only interface; ordinary `toSet()` results can
 * still be cast to `MutableSet` on the JVM and changed by application code.
 */
@EntktInternal
public fun <T> immutableSetSnapshotForInternalUse(values: Iterable<T>): Set<T> =
  Collections.unmodifiableSet(LinkedHashSet<T>().apply { addAll(values) })

/** Detach every set exposed by one lifecycle-rule edge-change snapshot. */
@EntktInternal
public fun <ID> snapshotEdgeChangesForInternalUse(changes: EdgeChanges<ID>): EdgeChanges<ID> =
  EdgeChanges(
    requestedSet = changes.requestedSet?.let(::immutableSetSnapshotForInternalUse),
    requestedAdds = immutableSetSnapshotForInternalUse(changes.requestedAdds),
    requestedRemoves = immutableSetSnapshotForInternalUse(changes.requestedRemoves),
    added = immutableSetSnapshotForInternalUse(changes.added),
    removed = immutableSetSnapshotForInternalUse(changes.removed),
  )

/**
 * Compute the database-delta [EdgeChanges] for one link-table M2M edge
 * given the caller's [pending] intent (captured in
 * [PendingEdgeOps]) and the [current] set of target ids already linked
 * to the owner (read from the junction table). Called from generated
 * `${Schema}Update.save()` after the canonical patch is built and the
 * junction rows are read; the result feeds into the privacy / validation
 * `edgeChanges` sidecar surfaced through
 * `${Schema}EdgeChangesView`.
 *
 * **Replacement mode** (`pending.requestedSet != null`): the requested
 * set is the final intended membership, so the delta is
 * `added = requestedSet - current` and `removed = current - requestedSet`.
 * The intent fields `requestedAdds` / `requestedRemoves` stay empty
 * because the mutator rejects mixed replacement+delta at the call
 * site.
 *
 * **Delta mode** (`pending.requestedAdds` / `requestedRemoves`
 * populated): the two intent sets are disjoint by construction — the
 * mutator rejects same-id mixed-direction calls (`add(x)` after
 * `remove(x)` and the reverse) at the call site, so no id can appear
 * in both sets. The database delta is straight set algebra:
 *
 *  - `added = requestedAdds - current` — ids the caller asked to add
 *    that are not already linked
 *  - `removed = requestedRemoves ∩ current` — ids the caller asked to
 *    remove that are currently linked
 *
 * The intent fields pass through verbatim. A `remove(x)` for an id
 * that isn't currently linked is a database no-op but still appears
 * in `requestedRemoves`, so a validator inspecting intent can reject
 * it.
 *
 * **Invariant checks.** [PendingEdgeOps]'s data class doesn't validate
 * its constructor, so this function enforces the two invariants the
 * generated mutator guarantees in normal usage:
 *
 *  1. Replacement / delta are mutually exclusive — `requestedSet`
 *     non-null implies both intent sets are empty.
 *  2. `requestedAdds` and `requestedRemoves` are disjoint.
 *
 * Either failing throws `IllegalArgumentException` (via `require`).
 * Generated mutators reject these states at their call sites and keep
 * their op logs private. The guards make the public utility safe for
 * direct callers that construct `PendingEdgeOps` manually.
 */
public fun <ID> computeEdgeChanges(
  pending: PendingEdgeOps<ID>,
  current: Set<ID>,
): EdgeChanges<ID> {
  require(
    pending.requestedSet == null ||
      (pending.requestedAdds.isEmpty() && pending.requestedRemoves.isEmpty()),
  ) {
    "PendingEdgeOps: requestedSet is mutually exclusive with requestedAdds / requestedRemoves"
  }
  require((pending.requestedAdds intersect pending.requestedRemoves).isEmpty()) {
    "PendingEdgeOps: requestedAdds and requestedRemoves must be disjoint " +
      "(overlap = ${pending.requestedAdds intersect pending.requestedRemoves})"
  }
  return if (pending.requestedSet != null) {
    val rs = pending.requestedSet
    EdgeChanges(
      requestedSet = rs,
      added = rs - current,
      removed = current - rs,
    )
  } else {
    EdgeChanges(
      requestedAdds = pending.requestedAdds,
      requestedRemoves = pending.requestedRemoves,
      added = pending.requestedAdds - current,
      removed = pending.requestedRemoves intersect current,
    )
  }
}
