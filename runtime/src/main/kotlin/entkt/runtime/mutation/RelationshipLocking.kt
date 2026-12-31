package entkt.runtime.mutation

/**
 * Which locks an update takes for its link-table many-to-many writes, beyond the lock on the owner
 * row that it always takes.
 *
 * [OwnerOnly], the default, does not coordinate with writes from the other side of the same link
 * table, which can then deadlock or overwrite each other. [Canonical] also takes one lock per pair
 * of rows, so both sides wait for each other. It protects only against writers that also choose
 * it, and needs a transaction and a driver that supports relationship locks.
 */
enum class RelationshipLocking {
  OwnerOnly,
  Canonical,
}
