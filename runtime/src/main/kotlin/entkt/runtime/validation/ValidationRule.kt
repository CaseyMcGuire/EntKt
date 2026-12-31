package entkt.runtime.validation

import entkt.runtime.rule.EntRuleClient
import entkt.runtime.rule.RuleBatch
import entkt.runtime.rule.RuleDecisions

/**
 * A scalar validation rule that evaluates one operation item.
 *
 * Scalar rules are also [BatchValidationRule]s: the default adapter evaluates
 * items serially in encounter order. All reached rules run —
 * [ValidationDecision.Invalid] results are collected, not short-circuited.
 */
fun interface ValidationRule<in Client : EntRuleClient, in Item> : BatchValidationRule<Client, Item> {
  @JvmSuppressWildcards
  fun validate(
    context: ValidationRuleContext<Client>,
    item: Item,
  ): ValidationDecision

  @JvmSuppressWildcards
  override fun validateBatch(
    context: ValidationRuleContext<Client>,
    batch: RuleBatch<Item>,
  ): RuleDecisions<ValidationDecision> =
    batch.decideEach { validate(context, it) }
}
