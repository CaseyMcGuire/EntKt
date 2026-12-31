package entkt.runtime.privacy

import entkt.runtime.rule.EntRuleClient
import entkt.runtime.rule.RuleBatch
import entkt.runtime.rule.RuleDecisions

/**
 * A privacy rule that decides for a whole batch of items at once. It returns its decisions through
 * [RuleBatch.decideEach], [RuleBatch.decideEachIndexed], `batch.allowAll()` or
 * `batch.denyAll(reason)`, which keep each decision with its item. It is never called with an empty
 * batch.
 *
 * `Viewer` is the application's viewer type. A rule written for a supertype of it, or for `Any`,
 * can be registered too.
 */
interface BatchPrivacyRule<in Viewer : Any, in Client : EntRuleClient, in Item> {
  @JvmSuppressWildcards
  fun runBatch(
    context: PrivacyRuleContext<Viewer, Client>,
    batch: RuleBatch<Item>,
  ): RuleDecisions<PrivacyDecision>
}
