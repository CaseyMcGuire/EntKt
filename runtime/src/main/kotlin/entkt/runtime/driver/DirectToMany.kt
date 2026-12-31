package entkt.runtime.driver

import entkt.query.EntktInternal
import entkt.query.Predicate
import entkt.runtime.query.EagerWindowStrategy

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
