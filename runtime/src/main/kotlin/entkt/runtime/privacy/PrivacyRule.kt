package entkt.runtime.privacy

import entkt.runtime.rule.EntRuleClient
import entkt.runtime.rule.RuleBatch
import entkt.runtime.rule.RuleDecisions

/**
 * A scalar privacy rule that evaluates one operation item.
 *
 * Scalar rules are also [BatchPrivacyRule]s: the default adapter evaluates
 * items serially in encounter order. Rules are evaluated in registration
 * order; the first non-[PrivacyDecision.Continue] result wins for each item.
 */
fun interface PrivacyRule<in Viewer : Any, in Client : EntRuleClient, in Item> : BatchPrivacyRule<Viewer, Client, Item> {
  @JvmSuppressWildcards
  fun run(
    context: PrivacyRuleContext<Viewer, Client>,
    item: Item,
  ): PrivacyDecision

  @JvmSuppressWildcards
  override fun runBatch(
    context: PrivacyRuleContext<Viewer, Client>,
    batch: RuleBatch<Item>,
  ): RuleDecisions<PrivacyDecision> =
    batch.decideEach { run(context, it) }
}
