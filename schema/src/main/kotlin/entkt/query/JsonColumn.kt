@file:MustUseReturnValues

package entkt.query

/**
 * A reference to a typed JSON column. Deliberately
 * **narrow**: addressable for SQL identity and — when nullable — null checks
 * only. It does NOT inherit the scalar equality / membership / ordering /
 * string helpers on [Column], which have no V1 meaning for a whole `jsonb`
 * document (whole-document equality, containment, and path predicates are
 * deferred).
 *
 * [T] is the typed-JSON Kotlin type exposed at the API boundary
 * (`@Serializable` under the default kotlinx mapper); it is a compile-time
 * witness here (the column ref carries no value).
 */
open class JsonColumn<E : Any, T>(override val name: String) : ColumnReference<E>
