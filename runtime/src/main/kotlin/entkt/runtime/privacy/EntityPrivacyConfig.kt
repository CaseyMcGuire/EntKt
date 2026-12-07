package entkt.runtime.privacy

import entkt.query.EntktInternal
import entkt.runtime.rule.EntRuleClient

/** Mutable privacy registrations for one entity. Generated code binds the viewer, client and item types. */
class EntityPrivacyConfig<
    Viewer : Any,
    RuleClient : EntRuleClient,
    LoadItem,
    CreateItem,
    UpdateItem,
    DeleteItem,
> {
    /** LOAD rules in registration order, including repeated registrations. */
    val loadRules: MutableList<BatchPrivacyRule<Viewer, RuleClient, LoadItem>> = mutableListOf()

    /** CREATE rules in registration order, including repeated registrations. */
    val createRules: MutableList<BatchPrivacyRule<Viewer, RuleClient, CreateItem>> = mutableListOf()

    /** UPDATE rules in registration order, including repeated registrations. */
    val updateRules: MutableList<BatchPrivacyRule<Viewer, RuleClient, UpdateItem>> = mutableListOf()

    /** DELETE rules in registration order, including repeated registrations. */
    val deleteRules: MutableList<BatchPrivacyRule<Viewer, RuleClient, DeleteItem>> = mutableListOf()

    /** Whether undecided UPDATE items fall back to CREATE privacy rules for their candidates. */
    var updateDerivesFromCreate: Boolean = false

    /** Whether undecided DELETE items fall back to CREATE privacy rules for their candidates. */
    var deleteDerivesFromCreate: Boolean = false

    /**
     * Copy the rule lists and derivation settings into a new configuration.
     * Later registrations on this one do not reach the copy. The rules themselves are shared.
     */
    @EntktInternal
    fun deepCopy(): EntityPrivacyConfig<Viewer, RuleClient, LoadItem, CreateItem, UpdateItem, DeleteItem> {
        val copy = EntityPrivacyConfig<Viewer, RuleClient, LoadItem, CreateItem, UpdateItem, DeleteItem>()
        copy.loadRules.addAll(loadRules)
        copy.createRules.addAll(createRules)
        copy.updateRules.addAll(updateRules)
        copy.deleteRules.addAll(deleteRules)
        copy.updateDerivesFromCreate = updateDerivesFromCreate
        copy.deleteDerivesFromCreate = deleteDerivesFromCreate
        return copy
    }
}
