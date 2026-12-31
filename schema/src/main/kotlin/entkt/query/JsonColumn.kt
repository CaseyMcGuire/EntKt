@file:MustUseReturnValues

package entkt.query

/**
 * A reference to a typed JSON column. It can be named and, when nullable, checked for null. It has
 * none of [Column]'s equality, membership or ordering predicates. `T` is the Kotlin type the column
 * holds.
 */
open class JsonColumn<E : Any, T>(override val name: String) : ColumnReference<E>
