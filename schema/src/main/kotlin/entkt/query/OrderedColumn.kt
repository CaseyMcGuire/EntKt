@file:MustUseReturnValues

package entkt.query

/**
 * A column the database can sort and range-compare. The order is the
 * database's: for a UUID it is not the order of `UUID.compareTo`.
 */
open class OrderedColumn<E : Any, T>(name: String) :
  Column<E, T>(name), GroupableColumn<E, T> {
  // Group keys for ordered columns are already decoded to their Kotlin type
  // by the driver (e.g. INSTANT → Instant, INT → Int), so decoding is identity.
  @Suppress("UNCHECKED_CAST")
  override fun decodeKey(raw: Any?): T? = raw as T?

  infix fun gt(value: T): Predicate<E> = Predicate.Leaf(name, Op.GT, value)
  infix fun gte(value: T): Predicate<E> = Predicate.Leaf(name, Op.GTE, value)
  infix fun lt(value: T): Predicate<E> = Predicate.Leaf(name, Op.LT, value)
  infix fun lte(value: T): Predicate<E> = Predicate.Leaf(name, Op.LTE, value)

  fun asc(): OrderField<E> = OrderField(name, OrderDirection.ASC)
  fun desc(): OrderField<E> = OrderField(name, OrderDirection.DESC)

  /**
   * Order by a [direction] chosen at runtime — lets dynamic-sort callers
   * write `column.order(dir)` instead of branching on [asc]/[desc].
   */
  fun order(direction: OrderDirection): OrderField<E> = OrderField(name, direction)
}
