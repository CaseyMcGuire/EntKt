@file:MustUseReturnValues

package entkt.query

/**
 * Marker interface for nullable columns. Only columns implementing this
 * interface get the [isNull] / [isNotNull] extensions — non-nullable
 * columns reject those checks at compile time.
 */
interface Nullable
