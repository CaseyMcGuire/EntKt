package entkt.runtime.query

import entkt.query.Op
import entkt.query.Predicate

/**
 * An interceptor that hides rows whose timestamp column is set: the runtime half of soft
 * deletion. Register it per entity:
 *
 *     val client = EntClient(driver) {
 *         interceptors {
 *             posts(ExcludeDeleted(), name = "soft-delete")
 *         }
 *     }
 *
 * It adds `column IS NULL` to every read of the entity that interceptors run for, including edge
 * loads, edge predicates and the row selection of `deleteMany`. Registered on a junction entity,
 * it also filters the junction read of an eager many-to-many load, but not yet a many-to-many
 * traversal or edge predicate.
 *
 * [column] defaults to `deleted_at`, the column of the [entkt.schema.DeletedAt] mixin. There is no
 * per-query way to include deleted rows; use a client without this interceptor for that.
 */
class ExcludeDeleted<E : Any>(
  private val column: String = "deleted_at",
) : QueryInterceptor<Any, E> {
  override fun intercept(scope: InterceptScope<E>, context: QueryContext<Any>) {
    scope.addPredicate(Predicate.Leaf(column, Op.IS_NULL, null))
  }
}
