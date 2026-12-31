package entkt.runtime.validation

import entkt.runtime.rule.EntRuleClient
import entkt.runtime.rule.RuleBatch
import entkt.runtime.rule.RuleDecisions

/** Construct an explicitly batch-aware validation rule. */
fun <Client : EntRuleClient, Item> batchValidationRule(
  block: (
    context: ValidationRuleContext<Client>,
    batch: RuleBatch<Item>,
  ) -> RuleDecisions<ValidationDecision>,
): BatchValidationRule<Client, Item> = object : BatchValidationRule<Client, Item> {
  override fun validateBatch(
    context: ValidationRuleContext<Client>,
    batch: RuleBatch<Item>,
  ): RuleDecisions<ValidationDecision> = block(context, batch)
}
