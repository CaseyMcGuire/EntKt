package entkt.runtime.hook

/**
 * A hook that changes the states of a whole batch at once. It returns the batch through
 * [MutationBatch.mapStates] or [MutationBatch.mapStatesIndexed], which keep each state in its
 * place. A batch from another call is rejected.
 */
interface BatchTransformingHook<State> {
  fun transformBatch(states: MutationBatch<State>): MutationBatch<State>
}

/** Construct an explicitly batch-aware transforming hook. */
fun <State> batchTransformingHook(
  transform: (MutationBatch<State>) -> MutationBatch<State>,
): BatchTransformingHook<State> = object : BatchTransformingHook<State> {
  override fun transformBatch(states: MutationBatch<State>): MutationBatch<State> =
    transform(states)
}
