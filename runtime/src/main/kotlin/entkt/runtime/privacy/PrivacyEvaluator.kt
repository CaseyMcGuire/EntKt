package entkt.runtime.privacy

import entkt.query.EntktInternal
import entkt.runtime.result.EntBatchRuleContractException
import entkt.runtime.rule.EntRuleClient
import entkt.runtime.rule.RuleBatch
import entkt.runtime.rule.RuleDecisions
import entkt.runtime.rule.decisionsForInternalUse

/** Runs one rule list over an operation's inputs until each input is allowed or denied. */
@EntktInternal
class PrivacyEvaluator<Viewer : Any, Client : EntRuleClient, Input>(
    entityName: String,
    operation: PrivacyOperation,
    private val rules: List<BatchPrivacyRule<Viewer, Client, Input>>,
) {
    private val lifecycle = "$entityName ${operation.name} privacy"
    private val unresolvedReason = "no ${operation.name.lowercase()} rule allowed access"

    /**
     * Returns one outcome per input, in input order. A privacy bypass allows every input without running a rule.
     * An input that no rule allows or denies is denied.
     */
    fun evaluate(
        viewerContext: ViewerContext<Viewer>,
        client: Client,
        inputs: List<Input>,
    ): PrivacyEvaluation<Input> {
        val decisions = when (viewerContext) {
            is ViewerContext.PrivacyBypass -> List(inputs.size) { PrivacyDecision.Allow }
            is ViewerContext.AsViewer -> evaluateRules(PrivacyRuleContext(viewerContext, client), inputs)
        }

        val outcomes = inputs.mapIndexed { index, input ->
            when (val decision = decisions[index]) {
                PrivacyDecision.Allow -> PrivacyOutcome.Allowed(input)
                is PrivacyDecision.Deny -> PrivacyOutcome.Denied(input, decision.reason)
                PrivacyDecision.Continue -> PrivacyOutcome.Denied(input, unresolvedReason)
            }
        }
        return PrivacyEvaluation(outcomes)
    }

    /** Each rule receives only the inputs that earlier rules left unresolved, and all rules share [context]. */
    private fun evaluateRules(
        context: PrivacyRuleContext<Viewer, Client>,
        inputs: List<Input>,
    ): List<PrivacyDecision> {
        val decisions = MutableList<PrivacyDecision>(inputs.size) { PrivacyDecision.Continue }
        var unresolvedIndexes = inputs.indices.toList()

        for (rule in rules) {
            if (unresolvedIndexes.isEmpty()) {
                break
            }

            val batch = RuleBatch.from(unresolvedIndexes.map { inputIndex -> inputs[inputIndex] })
            val batchDecisions = checkedDecisions(batch, rule.runBatch(context, batch))
            val stillUnresolvedIndexes = ArrayList<Int>(unresolvedIndexes.size)
            unresolvedIndexes.forEachIndexed { batchIndex, inputIndex ->
                when (val decision = batchDecisions[batchIndex]) {
                    PrivacyDecision.Allow -> decisions[inputIndex] = PrivacyDecision.Allow
                    is PrivacyDecision.Deny -> decisions[inputIndex] = decision
                    PrivacyDecision.Continue -> stillUnresolvedIndexes += inputIndex
                    else -> throw EntBatchRuleContractException(
                        lifecycle = lifecycle,
                        expectedSize = batch.size,
                        actualSize = batchDecisions.size,
                        invalidDecisionIndex = batchIndex,
                    )
                }
            }
            unresolvedIndexes = stillUnresolvedIndexes
        }

        return decisions
    }

    private fun checkedDecisions(
        batch: RuleBatch<*>,
        ruleDecisions: RuleDecisions<PrivacyDecision>?,
    ): List<*> {
        // Java callbacks can violate Kotlin's non-null result and element types.
        val decisions = ruleDecisions?.let { batch.decisionsForInternalUse(lifecycle, it) }
            ?: throw EntBatchRuleContractException(lifecycle, batch.size, actualSize = null)
        if (decisions.size != batch.size) {
            throw EntBatchRuleContractException(lifecycle, batch.size, decisions.size)
        }
        return decisions
    }
}
