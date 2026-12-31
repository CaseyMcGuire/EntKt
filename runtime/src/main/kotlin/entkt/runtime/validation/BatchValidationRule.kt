package entkt.runtime.validation

import entkt.runtime.rule.EntRuleClient
import entkt.runtime.rule.RuleBatch
import entkt.runtime.rule.RuleDecisions

/**
 * A validation rule that decides for a whole batch of items at once. It returns its decisions
 * through [RuleBatch.decideEach] or [RuleBatch.decideEachIndexed], which keep each decision with
 * its item. It is never called with an empty batch.
 */
interface BatchValidationRule<in Client : EntRuleClient, in Item> {
  @JvmSuppressWildcards
  fun validateBatch(
    context: ValidationRuleContext<Client>,
    batch: RuleBatch<Item>,
  ): RuleDecisions<ValidationDecision>
}
