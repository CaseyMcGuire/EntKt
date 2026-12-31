@file:MustUseReturnValues

package entkt.query

/**
 * A typed reference to a column of a generated entity, such as `User.email`. It offers the
 * predicates every column has: equality and membership. `E` is the entity, so a `Column<User, T>`
 * cannot filter a query of posts; `T` is the value type.
 *
 * Ordering is on [OrderedColumn] and [EnumColumn], so that ordering by a column with no order,
 * such as bytes, does not compile.
 */
open class Column<E : Any, T>(override val name: String) : ColumnReference<E> {
  open infix fun eq(value: T): Predicate<E> = Predicate.Leaf(name, Op.EQ, value)
  open infix fun neq(value: T): Predicate<E> = Predicate.Leaf(name, Op.NEQ, value)

  // The collection is not copied here, so a driver can reject one that is too long without building it.
  open infix fun `in`(values: Collection<T>): Predicate<E> =
    Predicate.Leaf(name, Op.IN, values)
  open infix fun notIn(values: Collection<T>): Predicate<E> =
    Predicate.Leaf(name, Op.NOT_IN, values)
}

// ---------- Nullable variants ----------
//
// Each kind has a parallel Nullable* class that mixes in the [Nullable]
// marker. The codegen picks which variant to instantiate based on the
// field's nullability, so a non-null field's column ref simply does not
// expose isNull/isNotNull.

/**
 * isNull predicate. Only visible when the receiver column is both a
 * [Column] and [Nullable], giving compile-time rejection of isNull
 * checks on non-nullable fields. The phantom entity scope [E] flows
 * from the receiver into the resulting predicate.
 */
fun <E : Any, C> C.isNull(): Predicate<E> where C : Column<E, *>, C : Nullable =
  Predicate.Leaf(name, Op.IS_NULL, null)

fun <E : Any, C> C.isNotNull(): Predicate<E> where C : Column<E, *>, C : Nullable =
  Predicate.Leaf(name, Op.IS_NOT_NULL, null)
