package entkt.runtime.validation

import entkt.runtime.rule.EntRuleClient

/** Shared registration DSL bound to an entity's client and lifecycle item types. */
abstract class EntityValidationScope<
    RuleClient : EntRuleClient,
    CreateItem,
    UpdateItem,
    DeleteItem,
> protected constructor(
    private val config: EntityValidationConfig<RuleClient, CreateItem, UpdateItem, DeleteItem>,
) {
    /** Append scalar or batch CREATE validators in the supplied order without evaluating them. */
    fun create(vararg rules: BatchValidationRule<RuleClient, CreateItem>) {
        config.createRules.addAll(rules)
    }

    /** Append scalar or batch UPDATE validators in the supplied order without evaluating them. */
    fun update(vararg rules: BatchValidationRule<RuleClient, UpdateItem>) {
        config.updateRules.addAll(rules)
    }

    /** Append scalar or batch DELETE validators in the supplied order without evaluating them. */
    fun delete(vararg rules: BatchValidationRule<RuleClient, DeleteItem>) {
        config.deleteRules.addAll(rules)
    }

    /** Also apply CREATE validators to the UPDATE candidate, in addition to UPDATE validators. */
    fun updateDerivesFromCreate() {
        config.updateDerivesFromCreate = true
    }
}
