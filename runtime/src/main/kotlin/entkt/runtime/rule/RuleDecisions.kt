package entkt.runtime.rule

/**
 * Read-only decisions correlated to the [RuleBatch] that created them.
 *
 * Callers may inspect and compare decisions, which keeps batch rules directly
 * testable and allows decorators to transform a delegated result through the
 * provenance-preserving [mapDecisions] operation. Rule implementations cannot
 * construct this type from an arbitrary list; use [RuleBatch.decideEach] or
 * [RuleBatch.decideEachIndexed].
 */
sealed interface RuleDecisions<out D> : List<D> {
  /**
   * Transform every decision while retaining this result's originating
   * batch. Decorators should use this instead of copying indexed values into
   * a new batch, which would discard stale-result detection.
   */
  fun <R> mapDecisions(transform: (D) -> R): RuleDecisions<R>
}
