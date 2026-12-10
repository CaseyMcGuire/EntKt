@file:OptIn(entkt.query.EntktInternal::class)

package entkt.runtime.driver

import entkt.query.EntktInternal
import entkt.query.OrderField
import entkt.query.Predicate
import entkt.runtime.query.EagerWindowStrategy

/** Where each parent's offset and limit are applied during a direct to-many eager read. */
public enum class DirectToManyWindowCapability {
    /** [DatabaseDriver.queryDirectToMany] applies per-parent windows in storage. */
    NATIVE,

    /**
     * The runtime groups all matching rows from [DatabaseDriver.query] by parent
     * and applies each parent's window in memory.
     */
    EMULATED,
}

/**
 * Fetch the ordered target rows for [sourceKeys] through [targetForeignKey],
 * with a separate [window] for each parent.
 *
 * The target read interceptors see the relationship constraint once, before this
 * query is constructed. The driver applies it together with [targetPredicates].
 */
@EntktInternal
public data class DirectToManyQuery(
    /** Storage table of the target entity. */
    val targetTable: String,
    /** Parent keys in encounter order. Repeated keys match the same target rows only once. */
    val sourceKeys: List<Any>,
    /** The target-side FK column the relationship matches on. */
    val targetForeignKey: String,
    /** The frozen predicates contributed by the caller and the target read interceptors. */
    val targetPredicates: List<Predicate<*>>,
    /**
     * Order used for both per-parent ranking and the full result. When the caller's
     * order omits the primary key, the runtime appends it in ascending order to break ties.
     */
    val effectiveOrder: List<OrderField<*>>,
    /** The per-parent window to apply. */
    val window: PerParentWindow,
)

/**
 * Skip [offset] rows for each parent, then take up to [limit] rows in order.
 * A null limit includes all remaining rows. Drivers compute `offset + limit`
 * in `Long` or wider to avoid overflow.
 */
@EntktInternal
public data class PerParentWindow(
    val offset: Int,
    val limit: Int?,
) {
    init {
        require(offset >= 0) { "per-parent offset must be non-negative; was $offset" }
        require(limit == null || limit >= 0) { "per-parent limit must be non-negative; was $limit" }
    }
}

/**
 * A target row and the key used to group it with its parent. [sourceKey] must
 * equal the row's decoded [DirectToManyQuery.targetForeignKey] value.
 */
@EntktInternal
public data class RelatedRow(
    val sourceKey: Any?,
    val targetRow: Map<String, Any?>,
)

/**
 * Rows in [DirectToManyQuery.effectiveOrder] and the strategy used to fetch them.
 *
 * [EagerWindowStrategy.STORAGE_NATIVE] means the driver applied each parent's window.
 * [EagerWindowStrategy.IN_MEMORY_EMULATED] returns all matching rows for the caller
 * to group and window. Drivers omit internal ranking columns from [RelatedRow.targetRow].
 */
@EntktInternal
public data class RelatedRows(
    val rows: List<RelatedRow>,
    val strategy: EagerWindowStrategy,
)

/**
 * Execute a direct to-many eager read using the [capability] sampled before the target
 * read interceptors ran. Using the same sample keeps the bind budget consistent with
 * the read strategy. Empty parent keys or a zero limit skip the driver read.
 *
 * For emulation, [emulationPredicates] must contain the complete frozen predicate list
 * in its original order, including the relationship constraint.
 */
@EntktInternal
public fun executeDirectToMany(
    driver: DatabaseDriver,
    query: DirectToManyQuery,
    emulationPredicates: List<Predicate<*>>,
    capability: DirectToManyWindowCapability,
): RelatedRows {
    if (query.sourceKeys.isEmpty() || query.window.limit == 0) {
        val strategy = when (capability) {
            DirectToManyWindowCapability.NATIVE -> EagerWindowStrategy.STORAGE_NATIVE
            DirectToManyWindowCapability.EMULATED -> EagerWindowStrategy.IN_MEMORY_EMULATED
        }
        return RelatedRows(emptyList(), strategy)
    }
    return when (capability) {
        DirectToManyWindowCapability.NATIVE -> driver.executeRead { driver.queryDirectToMany(query) }
        DirectToManyWindowCapability.EMULATED -> {
            val rows = driver.executeRead {
                driver.query(
                    query.targetTable,
                    emulationPredicates,
                    query.effectiveOrder,
                    null,
                    null,
                )
            }
            RelatedRows(
                rows.map { RelatedRow(it[query.targetForeignKey], it) },
                EagerWindowStrategy.IN_MEMORY_EMULATED,
            )
        }
    }
}
