package entkt.runtime.query

/**
 * Whether an edge of a returned entity was loaded.
 *
 * `Unloaded` means the query did not ask for the edge, so nothing is known about it.
 * `Loaded(value)` means it did: a list for a to-many edge, empty when nothing matched, or a
 * nullable target for a to-one edge. `Loaded(null)` is possible even for a required foreign key,
 * since a predicate, an interceptor or a limit can exclude the target.
 *
 * [loadedOrNull] keeps the difference, [valueOrNull] drops it, and [requireLoaded] throws when the
 * edge was not loaded.
 */
sealed interface EdgeState<out T> {
  data object Unloaded : EdgeState<Nothing>
  data class Loaded<out T>(val value: T) : EdgeState<T>
}

/**
 * True when this edge was loaded — the state is [EdgeState.Loaded],
 * whatever its value (including a loaded `null` or an empty list).
 */
val EdgeState<*>.isLoaded: Boolean
  get() = this is EdgeState.Loaded

/**
 * The [EdgeState.Loaded] wrapper, or `null` when the edge was not
 * loaded. Returns the wrapper rather than its value so a loaded to-one
 * edge with no target — `Loaded(null)` — stays distinguishable from
 * [EdgeState.Unloaded]. Use [valueOrNull] when collapsing the two is
 * intentional.
 */
fun <T> EdgeState<T>.loadedOrNull(): EdgeState.Loaded<T>? = when (this) {
  is EdgeState.Loaded -> this
  EdgeState.Unloaded -> null
}

/**
 * The loaded value, or `null` when the edge was not loaded. This is
 * the deliberately lossy convenience: for a to-one edge it collapses
 * "not loaded" and "loaded, no related row" into one `null`. Callers
 * that need that distinction use [loadedOrNull] instead.
 */
fun <T> EdgeState<T>.valueOrNull(): T? = when (this) {
  is EdgeState.Loaded -> value
  EdgeState.Unloaded -> null
}

/**
 * The loaded value — including a loaded `null` for a to-one edge with
 * no returned target. Throws [EdgeNotLoadedException] when the edge was
 * not loaded; requiring an edge the query never selected is a
 * programming error, not an operational query failure.
 */
fun <T> EdgeState<T>.requireLoaded(): T = when (this) {
  is EdgeState.Loaded -> value
  EdgeState.Unloaded -> throw EdgeNotLoadedException()
}
