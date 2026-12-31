@file:MustUseReturnValues

package entkt.query

/**
 * A typed reference to a column in a generated entity. Exposes the
 * predicates that are valid for *every* column kind (equality and set
 * membership).
 *
 * Type parameters:
 *  - [E]: the entity scope the column belongs to — a `Column<User, T>`
 *    cannot be used to build a predicate for a `PostQuery`.
 *  - [T]: the column's value type.
 *
 * Column refs are emitted on the generated entity's companion object,
 * e.g. `User.active`, `User.age`, `User.email`.
 *
 * Ordering helpers (`asc()` / `desc()`) deliberately do NOT live on the
 * base `Column`. They live on [OrderedColumn] / [EnumColumn] so that a
 * column with no order (notably a `Column<E, Bytes>` for
 * `FieldType.BYTES`) rejects `orderBy(col.asc())` at compile time.
 */
open class Column<E : Any, T>(override val name: String) : ColumnReference<E> {
  open infix fun eq(value: T): Predicate<E> = Predicate.Leaf(name, Op.EQ, value)
  open infix fun neq(value: T): Predicate<E> = Predicate.Leaf(name, Op.NEQ, value)

  // Deliberately NO eager copy of the collection: operands are
  // semantically snapshotted at terminal entry, AFTER the driver's
  // bind-capacity check has consulted the collection's O(1) size —
  // so an over-budget operand is rejected without ever being
  // materialized, and the DSL behaves exactly like raw
  // `Predicate.Leaf` construction (mutations between construction
  // and the terminal are observed at chain entry, as everywhere
  // else).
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
