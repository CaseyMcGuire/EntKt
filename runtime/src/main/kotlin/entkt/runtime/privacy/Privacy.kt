package entkt.runtime.privacy

import entkt.runtime.rule.EntRuleClient
import entkt.runtime.rule.RuleBatch
import entkt.runtime.rule.RuleDecisions

/**
 * Construct an explicitly batch-aware privacy rule.
 *
 * The ordinary interface plus named factory keeps batch-taking callbacks
 * explicit at Kotlin registration sites. Use [PrivacyRule] for a scalar callback.
 */
fun <Viewer : Any, Client : EntRuleClient, Item> batchPrivacyRule(
  block: (
    context: PrivacyRuleContext<Viewer, Client>,
    batch: RuleBatch<Item>,
  ) -> RuleDecisions<PrivacyDecision>,
): BatchPrivacyRule<Viewer, Client, Item> = object : BatchPrivacyRule<Viewer, Client, Item> {
  override fun runBatch(
    context: PrivacyRuleContext<Viewer, Client>,
    batch: RuleBatch<Item>,
  ): RuleDecisions<PrivacyDecision> = block(context, batch)
}

/**
 * Allow every item in this batch, including duplicate or equal items.
 *
 * Equivalent to `decideEach { PrivacyDecision.Allow }`: the read-only result
 * remains tied to this exact batch, and an empty batch produces empty decisions.
 * Returning these decisions from a rule finalizes each supplied item; later rules skip it.
 */
fun RuleBatch<*>.allowAll(): RuleDecisions<PrivacyDecision> =
  decideEach { PrivacyDecision.Allow }

/**
 * Deny every item in this batch with [reason], including duplicate or equal items.
 *
 * Equivalent to `decideEach { PrivacyDecision.Deny(reason) }`: the read-only result
 * remains tied to this exact batch, and an empty batch produces empty decisions.
 * Returning these decisions from a rule finalizes each supplied item; later rules skip it.
 */
fun RuleBatch<*>.denyAll(reason: String): RuleDecisions<PrivacyDecision> =
  decideEach { PrivacyDecision.Deny(reason) }

/**
 * A rule that allows everything. It fits every rule slot of every entity: `load(allowAll)`,
 * `create(allowAll)` and so on. Nothing is allowed without a rule, so this is how an entity is
 * made open on purpose.
 */
val allowAll: PrivacyRule<Any, EntRuleClient, Any?> = PrivacyRule { _, _ -> PrivacyDecision.Allow }
