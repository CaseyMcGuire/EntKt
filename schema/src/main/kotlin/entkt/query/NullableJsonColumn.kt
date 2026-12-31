@file:MustUseReturnValues

package entkt.query

/**
 * A nullable JSON column. Adds [isNull] / [isNotNull] as members (rather than
 * the [Nullable]-gated extensions used for [Column]) so a non-null JSON column
 * exposes no predicates at all.
 */
class NullableJsonColumn<E : Any, T>(name: String) : JsonColumn<E, T>(name) {
  fun isNull(): Predicate<E> = Predicate.Leaf(name, Op.IS_NULL, null)
  fun isNotNull(): Predicate<E> = Predicate.Leaf(name, Op.IS_NOT_NULL, null)
}
