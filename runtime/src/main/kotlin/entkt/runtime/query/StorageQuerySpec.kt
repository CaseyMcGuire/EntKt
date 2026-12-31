package entkt.runtime.query

import entkt.query.OrderField
import entkt.query.Predicate
import entkt.query.QueryFlag

/**
 * The final, immutable description of one database read. The storage layer receives this and not
 * the [QuerySpecBuilder], so it cannot change the query.
 */
public data class StorageQuerySpec<E : Any> public constructor(
  val table: String,
  /**
   * Every predicate, in the order caller, structural, interceptor. The first [callerPredicateCount]
   * are the caller's and the next [structuralPredicateCount] are the framework's.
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
