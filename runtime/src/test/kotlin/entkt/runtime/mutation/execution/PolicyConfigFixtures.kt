package entkt.runtime.mutation.execution

import entkt.runtime.privacy.BatchPrivacyRule
import entkt.runtime.privacy.EntityPrivacyConfig
import entkt.runtime.rule.EntRuleClient
import entkt.runtime.validation.BatchValidationRule
import entkt.runtime.validation.EntityValidationConfig

/** Build a privacy configuration the way a policy registration would leave it. */
internal fun <
    Viewer : Any,
    RuleClient : EntRuleClient,
    LoadItem,
    CreateItem,
    UpdateItem,
    DeleteItem,
> privacyConfig(
    loadRules: List<BatchPrivacyRule<Viewer, RuleClient, LoadItem>>,
    createRules: List<BatchPrivacyRule<Viewer, RuleClient, CreateItem>>,
    updateRules: List<BatchPrivacyRule<Viewer, RuleClient, UpdateItem>>,
    deleteRules: List<BatchPrivacyRule<Viewer, RuleClient, DeleteItem>>,
    updateDerivesFromCreate: Boolean,
    deleteDerivesFromCreate: Boolean,
): EntityPrivacyConfig<Viewer, RuleClient, LoadItem, CreateItem, UpdateItem, DeleteItem> {
    val config = EntityPrivacyConfig<Viewer, RuleClient, LoadItem, CreateItem, UpdateItem, DeleteItem>()
    config.loadRules.addAll(loadRules)
    config.createRules.addAll(createRules)
    config.updateRules.addAll(updateRules)
    config.deleteRules.addAll(deleteRules)
    config.updateDerivesFromCreate = updateDerivesFromCreate
    config.deleteDerivesFromCreate = deleteDerivesFromCreate
    return config
}

/** Build a validation configuration the way a policy registration would leave it. */
internal fun <
    RuleClient : EntRuleClient,
    CreateItem,
    UpdateItem,
    DeleteItem,
> validationConfig(
    createRules: List<BatchValidationRule<RuleClient, CreateItem>>,
    updateRules: List<BatchValidationRule<RuleClient, UpdateItem>>,
    deleteRules: List<BatchValidationRule<RuleClient, DeleteItem>>,
    updateDerivesFromCreate: Boolean,
): EntityValidationConfig<RuleClient, CreateItem, UpdateItem, DeleteItem> {
    val config = EntityValidationConfig<RuleClient, CreateItem, UpdateItem, DeleteItem>()
    config.createRules.addAll(createRules)
    config.updateRules.addAll(updateRules)
    config.deleteRules.addAll(deleteRules)
    config.updateDerivesFromCreate = updateDerivesFromCreate
    return config
}
