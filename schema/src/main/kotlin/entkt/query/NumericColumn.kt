@file:MustUseReturnValues

package entkt.query

/**
 * A numeric column (INT / LONG / FLOAT / DOUBLE). Retains numeric kind metadata
 * for typed adapters over low-level driver operations.
 */
open class NumericColumn<E : Any, T : Comparable<T>>(name: String) : ComparableColumn<E, T>(name)
