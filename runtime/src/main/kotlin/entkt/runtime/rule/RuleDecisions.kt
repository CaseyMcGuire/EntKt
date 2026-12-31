package entkt.runtime.rule

/**
 * The decisions of one batch rule call, each at the position of its item. A rule gets one from
 * [RuleBatch.decideEach] or [RuleBatch.decideEachIndexed] and cannot build one from a list.
 * [mapDecisions] changes the decisions and keeps the link to the batch.
 */
sealed interface RuleDecisions<out D> : List<D> {
  /**
   * Transform every decision while retaining this result's originating
   * batch. Decorators should use this instead of copying indexed values into
   * a new batch, which would discard stale-result detection.
   */
  fun <R> mapDecisions(transform: (D) -> R): RuleDecisions<R>
}
