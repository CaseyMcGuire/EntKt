package entkt.runtime.privacy

import entkt.runtime.rule.EntRuleClient
import entkt.runtime.rule.RuleBatch
import entkt.runtime.rule.RuleDecisions

/**
 * A privacy rule that can evaluate an ordered batch of operation items.
 *
 * Implementations return decisions through [RuleBatch.decideEach],
 * [RuleBatch.decideEachIndexed], or the privacy-specific `batch.allowAll()` and
 * `batch.denyAll(reason)` helpers. Those operations preserve correlation with
 * the supplied items; callers cannot construct or reorder the result directly.
 * Generated lifecycle evaluators never invoke a rule with an empty batch.
 *
 * `Viewer` is the application's viewer type. Rules are contravariant in it, so
 * a rule written against a supertype of that type, or against `Any`, registers
 * in a slot typed for it.
 */
interface BatchPrivacyRule<in Viewer : Any, in Client : EntRuleClient, in Item> {
  @JvmSuppressWildcards
  fun runBatch(
    context: PrivacyRuleContext<Viewer, Client>,
    batch: RuleBatch<Item>,
  ): RuleDecisions<PrivacyDecision>
}
