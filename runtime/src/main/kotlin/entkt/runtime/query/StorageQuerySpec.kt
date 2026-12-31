package entkt.runtime.query

import entkt.query.OrderField
import entkt.query.Predicate
import entkt.query.QueryFlag

/**
 * The final immutable description of one database read. Distinct from the
 * mutable [QuerySpecBuilder] so the storage layer receives query values without
 * gaining access to interceptor mutation APIs.
 *
 * Typed in `E`: every layer above the
 * storage call carries the entity scope through. The resolved query's
 * `query.predicates: List<Predicate<E>>` flows into
 * `driver.query(table, query.predicates, ...)` through the
 * `List<out T>` variance — the driver method takes
 * `List<Predicate<*>>` and `List<Predicate<E>>` is assignable to
 * that, so erasure is implicit at the driver call (no `as` cast
 * needed in the caller).
 */
public data class StorageQuerySpec<E : Any> public constructor(
  val table: String,
  /**
   * The complete immutable predicate list, positionally attributed:
   * `[caller..., structural..., interceptor...]`. The first
   * [callerPredicateCount] entries are caller-authored, the next
   * [structuralPredicateCount] are framework structural predicates
   * (by-id leaves, traversal bridges, eager relationship `IN`s),
   * and the remainder are interceptor contributions. [QuerySpecBuilder.build]
   * produces this order from the builder's tagged buckets. The read query resolver
   * rewrites edge-predicate trees positionally, so
   * the slices stay valid on a positionally-mapped `copy`.
   */
  val predicates: List<Predicate<E>>,
  val orderBy: List<OrderField<E>>,
  val limit: Int?,
  val offset: Int?,
  val flags: Set<QueryFlag>,
  val annotations: Map<String, String>,
  /** Count of caller-authored predicates at the head of [predicates]. */
  val callerPredicateCount: Int = predicates.size,
  /** Count of framework structural predicates after the caller slice. */
  val structuralPredicateCount: Int = 0,
  /** Lock only the root table of this storage read. */
  val lockMode: QueryLockMode = QueryLockMode.None,
) {
  init {
    require(callerPredicateCount >= 0 && structuralPredicateCount >= 0) {
      "StorageQuerySpec attribution counts must be non-negative: " +
        "caller=$callerPredicateCount structural=$structuralPredicateCount"
    }
    require(callerPredicateCount + structuralPredicateCount <= predicates.size) {
      "StorageQuerySpec attribution overflow: caller=$callerPredicateCount + " +
        "structural=$structuralPredicateCount > predicates.size=${predicates.size}"
    }
  }

  /** The framework structural slice of [predicates]. */
  val structuralPredicates: List<Predicate<E>>
    get() = predicates.subList(
      callerPredicateCount,
      callerPredicateCount + structuralPredicateCount,
    )

  /**
   * [predicates] minus the structural slice — the caller and
   * interceptor predicates, in stored order. The native direct
   * to-many path hands these to the driver as the remaining target
   * predicates while the driver lowers the separately-attributed
   * relationship constraint itself.
   */
  val nonStructuralPredicates: List<Predicate<E>>
    get() = predicates.subList(0, callerPredicateCount) +
      predicates.subList(callerPredicateCount + structuralPredicateCount, predicates.size)
}
