package entkt.runtime.driver

import entkt.query.EntktInternal
import entkt.query.OrderField
import entkt.query.Predicate

/**
 * The target read interceptors see the relationship constraint once, before this
 * query is constructed. The driver applies it together with [targetPredicates].
 */
@EntktInternal
public data class DirectToManyQuery(
  val targetTable: String,
  /** Parent keys in encounter order. Repeated keys match the same target rows only once. */
  val sourceKeys: List<Any>,
  val targetForeignKey: String,
  /** The frozen predicates contributed by the caller and the target read interceptors. */
  val targetPredicates: List<Predicate<*>>,
  /**
   * Order used for both per-parent ranking and the full result. When the caller's
   * order omits the primary key, the runtime appends it in ascending order to break ties.
   */
  val effectiveOrder: List<OrderField<*>>,
  val window: PerParentWindow,
)
