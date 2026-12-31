@file:MustUseReturnValues

package entkt.query

/** A column of a Kotlin enum type. Its predicates compare the constant's name, which is what the row stores. */
open class EnumColumn<E : Any, T : Enum<T>>(
  name: String,
  /** Turns a stored name back into its constant. Generated code supplies it. */
  private val fromName: (String) -> T = {
    error("EnumColumn '$name' has no enum-decode metadata; build it via codegen to group by it")
  },
) : Column<E, T>(name), GroupableColumn<E, T> {
  /** Decode an enum group key — the driver returns the stored `.name` String. */
  override fun decodeKey(raw: Any?): T? = (raw as String?)?.let(fromName)

  override infix fun eq(value: T): Predicate<E> =
    Predicate.Leaf(name, Op.EQ, value.name)
  override infix fun neq(value: T): Predicate<E> =
    Predicate.Leaf(name, Op.NEQ, value.name)

  // The names are mapped lazily, so a driver can reject a list that is too long without building it.
  override infix fun `in`(values: Collection<T>): Predicate<E> =
    Predicate.Leaf(name, Op.IN, LazilyMappedOperands(values) { it.name })
  override infix fun notIn(values: Collection<T>): Predicate<E> =
    Predicate.Leaf(name, Op.NOT_IN, LazilyMappedOperands(values) { it.name })

  // Enums serialize to their .name string; ordering is alphabetical
  // on the name (not by ordinal). Declared here so EnumColumn can
  // be used in orderBy(...). EnumColumn does not extend OrderedColumn,
  // whose range predicates would bind the enum instead of its .name.
  fun asc(): OrderField<E> = OrderField(name, OrderDirection.ASC)
  fun desc(): OrderField<E> = OrderField(name, OrderDirection.DESC)

  /**
   * Order by a [direction] chosen at runtime — lets dynamic-sort callers
   * write `column.order(dir)` instead of branching on [asc]/[desc].
   */
  fun order(direction: OrderDirection): OrderField<E> = OrderField(name, direction)

  /**
   * An `IN` operand list that maps each element only when it is read. Its size is the source's, so
   * a driver can reject a list that is too long without building it.
   */
  private class LazilyMappedOperands<T, R>(
    private val source: Collection<T>,
    private val transform: (T) -> R,
  ) : AbstractCollection<R>() {
    override val size: Int get() = source.size
    override fun iterator(): Iterator<R> = source.asSequence().map(transform).iterator()
  }
}
