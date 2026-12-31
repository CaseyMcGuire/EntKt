@file:MustUseReturnValues

package entkt.query

/** An ordered column that MIN and MAX also accept. */
open class ComparableColumn<E : Any, T : Comparable<T>>(name: String) : OrderedColumn<E, T>(name)
