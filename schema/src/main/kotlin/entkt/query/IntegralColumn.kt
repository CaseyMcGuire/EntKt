@file:MustUseReturnValues

package entkt.query

/** An integer-typed numeric column (INT, LONG). */
open class IntegralColumn<E : Any, T : Comparable<T>>(name: String) : NumericColumn<E, T>(name)
