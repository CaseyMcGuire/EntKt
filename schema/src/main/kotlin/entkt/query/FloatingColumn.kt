@file:MustUseReturnValues

package entkt.query

/** A floating-typed numeric column (FLOAT, DOUBLE). */
open class FloatingColumn<E : Any, T : Comparable<T>>(name: String) : NumericColumn<E, T>(name)
