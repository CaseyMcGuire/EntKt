package entkt.runtime.validation

import entkt.query.EntktInternal
import entkt.runtime.rule.EntRuleClient

/** Mutable validation registrations for one entity. Generated code binds the client and item types. */
class EntityValidationConfig<
    RuleClient : EntRuleClient,
    CreateItem,
    UpdateItem,
    DeleteItem,
> {
    /** CREATE rules in registration order, including repeated registrations. */
    val createRules: MutableList<BatchValidationRule<RuleClient, CreateItem>> = mutableListOf()

    /** UPDATE rules in registration order, including repeated registrations. */
    val updateRules: MutableList<BatchValidationRule<RuleClient, UpdateItem>> = mutableListOf()

    /** DELETE rules in registration order, including repeated registrations. */
    val deleteRules: MutableList<BatchValidationRule<RuleClient, DeleteItem>> = mutableListOf()

    /**
     * Copy the rule lists into a new configuration.
     * Later registrations on this one do not reach the copy. The rules themselves are shared.
     */
    @EntktInternal
    fun deepCopy(): EntityValidationConfig<RuleClient, CreateItem, UpdateItem, DeleteItem> {
        val copy = EntityValidationConfig<RuleClient, CreateItem, UpdateItem, DeleteItem>()
        copy.createRules.addAll(createRules)
        copy.updateRules.addAll(updateRules)
        copy.deleteRules.addAll(deleteRules)
        return copy
    }
}
