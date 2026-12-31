package entkt.runtime.mutation

/**
 * What one save does to one link-table many-to-many edge: what the caller asked for, and what will
 * change in the database. Update privacy and validation rules receive it.
 *
 * [requestedSet], [requestedAdds] and [requestedRemoves] are the caller's calls, as in
 * [PendingEdgeOps]. [added] and [removed] are the ids that will be inserted into and deleted from the
 * link table, worked out against its current rows.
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
