@file:OptIn(entkt.query.EntktInternal::class)

package entkt.runtime.privacy

import entkt.runtime.rule.EntRuleClient

/**
 * Project final LOAD outcomes for tests of rule composition and callback contracts.
 * The evaluator builds its own rule context from [context]'s viewer context and client.
 */
internal fun <Client : EntRuleClient, Item> evaluateLoadDecisions(
    entityName: String,
    items: List<Item>,
    rules: List<BatchPrivacyRule<TestViewer, Client, Item>>,
    context: PrivacyRuleContext<TestViewer, Client>,
): List<PrivacyDecision> = PrivacyEvaluator(entityName, PrivacyOperation.LOAD, rules)
    .evaluate(context.callerViewerContext, context.client, items)
    .map { outcome ->
        when (outcome) {
            is PrivacyOutcome.Allowed -> PrivacyDecision.Allow
            is PrivacyOutcome.Denied -> PrivacyDecision.Deny(outcome.reason)
        }
    }
