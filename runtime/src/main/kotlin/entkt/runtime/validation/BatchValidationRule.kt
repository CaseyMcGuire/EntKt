package entkt.runtime.validation

import entkt.runtime.rule.EntRuleClient
import entkt.runtime.rule.RuleBatch
import entkt.runtime.rule.RuleDecisions

/**
 * A validation rule that can evaluate an ordered batch of operation items.
 *
 * Implementations return decisions through [RuleBatch.decideEach] or
 * [RuleBatch.decideEachIndexed]. Those operations preserve correlation with
 * the supplied items; callers cannot construct or reorder the result directly.
 * Generated lifecycle evaluators never invoke a rule with an empty batch.
 */
interface BatchValidationRule<in Client : EntRuleClient, in Item> {
  @JvmSuppressWildcards
  fun validateBatch(
    context: ValidationRuleContext<Client>,
    batch: RuleBatch<Item>,
  ): RuleDecisions<ValidationDecision>
}
