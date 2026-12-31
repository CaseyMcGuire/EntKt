package entkt.runtime.hook

/**
 * A hook that returns the state to pass to the next hook. It may also have side effects or throw.
 * It is a [BatchTransformingHook] too, applied to each state of a batch in order.
 */
fun interface TransformingHook<State> : BatchTransformingHook<State> {
  fun transform(state: State): State

  override fun transformBatch(states: MutationBatch<State>): MutationBatch<State> =
    states.mapStates(::transform)
}
