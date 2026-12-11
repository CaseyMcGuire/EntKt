package entkt.runtime.hook

import entkt.query.EntktInternal

/** Ordered transforming-hook registrations for a generated configuration DSL. */
@OptIn(EntktInternal::class)
class TransformingHookRegistry<State> @EntktInternal constructor() {
    /** The registered hooks in registration order. */
    @EntktInternal
    val hooks: List<BatchTransformingHook<State>>
        field = mutableListOf()

    /** Register one immutable state transformation at the end of this phase. */
    operator fun invoke(transform: (State) -> State) {
        hooks += TransformingHook(transform)
    }

    /** Register one explicitly batch-aware state transformation. */
    operator fun invoke(hook: BatchTransformingHook<State>) {
        hooks += hook
    }

    /** Append the hooks registered in [source], keeping their order. */
    internal fun addAll(source: TransformingHookRegistry<State>) {
        hooks.addAll(source.hooks)
    }
}
