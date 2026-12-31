package entkt.runtime.hook

import entkt.query.EntktInternal

/**
 * The hooks registered for one action, in order. The generated configuration DSL calls it:
 *
 * ```kotlin
 * afterCreate { entity -> /* ... */ }
 * afterCreate(batchActionHook { entities -> /* ... */ })
 * ```
 *
 * A generated client copies its hooks when it is built, so a later registration does not affect it.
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
