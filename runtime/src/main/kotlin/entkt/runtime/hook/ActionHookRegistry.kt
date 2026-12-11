package entkt.runtime.hook

import entkt.query.EntktInternal

/**
 * Ordered action-hook registrations used by generated configuration DSLs.
 *
 * Calling the registry preserves the generated hook DSL shape while keeping
 * registration storage and scalar-hook adaptation in runtime code:
 *
 * ```kotlin
 * afterCreate { entity -> /* ... */ }
 * afterCreate(batchActionHook { entities -> /* ... */ })
 * ```
 *
 * This registry is the mutable construction surface for an `EntClient`
 * configuration. A generated client copies its hook configuration when it is
 * constructed, so later changes to a retained configuration scope cannot
 * affect an existing client.
 */
@OptIn(EntktInternal::class)
class ActionHookRegistry<T> @EntktInternal constructor() {
    /** The registered hooks in registration order. */
    @EntktInternal
    val hooks: List<BatchActionHook<T>>
        field = mutableListOf()

    /** Register one scalar hook at the end of this lifecycle phase. */
    operator fun invoke(hook: (T) -> Unit) {
        hooks += ActionHook(hook)
    }

    /** Register one explicitly batch-aware hook at the end of this lifecycle phase. */
    operator fun invoke(hook: BatchActionHook<T>) {
        hooks += hook
    }

    /** Append the hooks registered in [source], keeping their order. */
    internal fun addAll(source: ActionHookRegistry<T>) {
        hooks.addAll(source.hooks)
    }
}
