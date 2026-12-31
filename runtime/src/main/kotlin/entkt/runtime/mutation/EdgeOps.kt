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
 * Works out what one save does to a link-table edge, from what the caller asked for ([pending])
 * and the target ids linked now ([current]).
 *
 * After `set(ids)`: `added = requestedSet - current` and `removed = current - requestedSet`. After
 * `add` and `remove` calls: `added = requestedAdds - current` and `removed` is the requested
 * removes that are linked now. What was requested is passed through unchanged, so a rule can still
 * see a `remove` of an id that is not linked.
 *
 * Throws [IllegalArgumentException] when [pending] holds both a set and adds or removes, or the
 * same id in adds and removes. The generated mutator never produces either.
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
