@file:MustUseReturnValues

package entkt.query

/**
 * A string column. Adds substring/prefix/suffix search on top of the
 * comparable ops.
 */
open class StringColumn<E : Any>(name: String) : ComparableColumn<E, String>(name) {
  infix fun contains(value: String): Predicate<E> =
    Predicate.Leaf(name, Op.CONTAINS, value)
  infix fun hasPrefix(value: String): Predicate<E> =
    Predicate.Leaf(name, Op.HAS_PREFIX, value)
  infix fun hasSuffix(value: String): Predicate<E> =
    Predicate.Leaf(name, Op.HAS_SUFFIX, value)
}
