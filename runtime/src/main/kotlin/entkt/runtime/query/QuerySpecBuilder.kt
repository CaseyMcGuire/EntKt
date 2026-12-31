@file:OptIn(entkt.query.EntktInternal::class)

package entkt.runtime.query

import entkt.query.OrderField
import entkt.query.Predicate
import entkt.query.QueryFlag

/**
 * A query while its interceptors run. It keeps the caller's, the framework's and the interceptors'
 * predicates apart, so that [QueryShape] can count each kind. [build] returns the finished
 * [StorageQuerySpec]. Interceptors change it only through their scope.
 */
public class QuerySpecBuilder<E : Any> public constructor(
  public val table: String,
  public val entity: kotlin.reflect.KClass<*>,
  callerPredicates: List<Predicate<E>>,
  structuralPredicates: List<Predicate<E>>,
  /**
   * The effective ordering storage will execute. For selected relationships,
   * the read query resolver appends primary-key ordering as a stable tie-breaker
   * before running interceptors. Otherwise this equals [callerOrderBy].
   */
  orderBy: List<OrderField<E>>,
  callerLimit: Int?,
  public val offset: Int?,
  flags: Set<QueryFlag>,
  initialAnnotations: Map<String, String> = emptyMap(),
  /**
   * The caller-authored ordering terms only, for authored-order
   * attribution on the shape views ([QueryShape.callerOrderBy] /
   * [UntypedQueryShape.hasCallerOrderBy]). Defaults to [orderBy]
   * for the non-eager call sites where the two are identical.
   */
  callerOrderBy: List<OrderField<E>> = orderBy,
  /**
   * The driver's check of how many parameters the query needs. It is called before the predicates
   * are copied, and again before each interceptor's predicate is, so an `IN` list that is too long
   * is rejected without being read.
   */
  private val requireBindCapacity: (Long) -> Unit = {},
  /**
   * True when the driver sends the framework's parent keys as one array parameter. Each such
   * predicate then counts as one parameter, so a large parent set is not rejected for its size.
   */
  structuralSingleBindTransport: Boolean = false,
  private val lockMode: QueryLockMode = QueryLockMode.None,
) {
  // Every predicate, order term and operand is copied when it enters, so a list the caller or an
  // interceptor still holds cannot change the query afterwards.
  //
  // The least number of parameters the stored predicates need. It is checked before the copies
  // below are made, and again before each interceptor's predicate is copied.
  private var minimumBoundParameters: Long =
    entkt.runtime.driver.minimumBindParameters(callerPredicates) +
      if (structuralSingleBindTransport) {
        structuralPredicates.size.toLong()
      } else {
        entkt.runtime.driver.minimumBindParameters(structuralPredicates)
      }

  init {
    requireBindCapacity(minimumBoundParameters)
  }

  private val predicates: MutableList<Tagged<E>> = mutableListOf<Tagged<E>>().apply {
    addAll(callerPredicates.map { Tagged(it.semanticSnapshot(), Source.CALLER) })
    addAll(structuralPredicates.map { Tagged(it.semanticSnapshot(), Source.STRUCTURAL) })
  }
  private val orderByList: MutableList<OrderField<E>> = orderBy.mapTo(mutableListOf()) { it.semanticSnapshot() }
  private val callerOrderByList: List<OrderField<E>> = callerOrderBy.map { it.semanticSnapshot() }
  private var currentLimit: Int? = callerLimit
  public val callerLimit: Int? = callerLimit

  /** Entry snapshot, like every other constructor input. */
  public val flags: Set<QueryFlag> = flags.toSet()
  private val annotationsMap: MutableMap<String, String> = LinkedHashMap<String, String>().apply {
    putAll(initialAnnotations)
  }

  /**
   * Adds a predicate from an interceptor. The parameter count is checked first, then the predicate
   * is copied, so the interceptor cannot change it later.
   */
  internal fun addInterceptorPredicate(predicate: Predicate<E>) {
    val candidate = minimumBoundParameters +
      entkt.runtime.driver.minimumBindParameters(listOf(predicate))
    requireBindCapacity(candidate)
    minimumBoundParameters = candidate
    predicates.add(Tagged(predicate.semanticSnapshot(), Source.INTERCEPTOR))
  }

  /** Clamps the effective limit to at most [max]; never raises. */
  internal fun clampLimit(max: Int) {
    require(max >= 0) { "limit clamp must be non-negative; was $max" }
    val cur = currentLimit
    currentLimit = if (cur == null) max else minOf(cur, max)
  }

  /** Sets the limit only when no limit is in place. */
  internal fun setDefaultLimit(default: Int) {
    require(default >= 0) { "default limit must be non-negative; was $default" }
    if (currentLimit == null) currentLimit = default
  }

  /** Writes or overwrites diagnostic metadata for later interceptors. */
  internal fun putAnnotation(key: String, value: String) {
    annotationsMap[key] = value
  }

  internal val effectiveLimit: Int? get() = currentLimit

  // ---- Shape projections (recomputed on each call — live, not snapshot) ----

  internal fun typedShape(): QueryShape<E> {
    // No cast needed — storage is typed in E already, the builder
    // and its predicates / orderBy lists all carry the same E.
    var caller = 0; var structural = 0; var interceptor = 0
    for (t in predicates) when (t.source) {
      Source.CALLER -> caller++
      Source.STRUCTURAL -> structural++
      Source.INTERCEPTOR -> interceptor++
    }
    // Detached snapshots per shape, for every operand-bearing
    // field: nothing the stored spec owns may be reachable
    // through a returned shape, or one consumer's mutation
    // (possible from Java, or via an unchecked cast) would
    // corrupt what later interceptors and the driver observe.
    return QueryShape(
      table = table,
      predicates = predicates.map { it.predicate.semanticSnapshot() },
      orderBy = orderByList.map { it.semanticSnapshot() },
      callerOrderBy = callerOrderByList.map { it.semanticSnapshot() },
      limit = currentLimit,
      callerLimit = callerLimit,
      offset = offset,
      flags = flags.toSet(),
      annotations = annotationsMap.toMap(),
      callerPredicateCount = caller,
      structuralPredicateCount = structural,
      interceptorPredicateCount = interceptor,
    )
  }

  internal fun untypedShape(): UntypedQueryShape {
    var caller = 0; var structural = 0; var interceptor = 0
    for (t in predicates) when (t.source) {
      Source.CALLER -> caller++
      Source.STRUCTURAL -> structural++
      Source.INTERCEPTOR -> interceptor++
    }
    return UntypedQueryShape(
      table = table,
      entity = entity,
      predicateCount = predicates.size,
      callerPredicateCount = caller,
      structuralPredicateCount = structural,
      interceptorPredicateCount = interceptor,
      limit = currentLimit,
      callerLimit = callerLimit,
      offset = offset,
      hasOrderBy = orderByList.isNotEmpty(),
      hasCallerOrderBy = callerOrderByList.isNotEmpty(),
      annotations = annotationsMap.toMap(),
    )
  }

  /**
   * The finished query, copied again in depth. A callback can run between two driver calls that use
   * the same query, so nothing a callback can reach may be shared with it.
   */
  internal fun build(): StorageQuerySpec<E> {
    // The stored list is [caller..., structural..., interceptor...]
    // by construction (entry seeds caller then structural;
    // interceptor additions append), which is the positional
    // contract [StorageQuerySpec]'s attribution slices rely on.
    var caller = 0
    var structural = 0
    for (t in predicates) when (t.source) {
      Source.CALLER -> caller++
      Source.STRUCTURAL -> structural++
      Source.INTERCEPTOR -> {}
    }
    return StorageQuerySpec(
      table = table,
      predicates = predicates.map { it.predicate.semanticSnapshot() },
      orderBy = orderByList.map { it.semanticSnapshot() },
      limit = currentLimit,
      offset = offset,
      flags = flags.toSet(),
      annotations = annotationsMap.toMap(),
      callerPredicateCount = caller,
      structuralPredicateCount = structural,
      lockMode = lockMode,
    )
  }

  private enum class Source { CALLER, STRUCTURAL, INTERCEPTOR }
  private data class Tagged<E : Any>(val predicate: Predicate<E>, val source: Source)
}

/**
 * Whether a limit means anything for this kind of read. It does for `ALL` and `EDGE_TRAVERSAL`. It
 * does not for a read of one row (`BY_ID`, `FIRST`), an eager load, whose windows are per parent,
 * an eager junction read, which must see every membership, or an edge predicate, which is an
 * EXISTS. The interceptor scopes use it so that a global maximum limit leaves those reads alone.
 */
internal fun limitOpsApply(operation: ReadOperation): Boolean = when (operation) {
  ReadOperation.ALL,
  ReadOperation.EDGE_TRAVERSAL -> true
  ReadOperation.BY_ID,
  ReadOperation.FIRST,
  ReadOperation.EAGER_LOAD,
  ReadOperation.EAGER_JUNCTION,
  ReadOperation.EDGE_PREDICATE,
  // DELETE_CANDIDATES: silent no-op so a MaxLimitInterceptor
  // doesn't accidentally turn deleteMany(...) into "delete the
  // first N matching rows" without the caller knowing — that's
  // a footgun a limit clamp shouldn't be allowed to set up.
  // reject() still fires, so a max-limit interceptor that wants
  // to gate broad deletes uses rejectIfLimitGreaterThan in the
  // normal way.
  ReadOperation.DELETE_CANDIDATES -> false
}
