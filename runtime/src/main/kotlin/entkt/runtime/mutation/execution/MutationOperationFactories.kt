@file:OptIn(entkt.query.EntktInternal::class)

package entkt.runtime.mutation.execution

import entkt.query.EntktInternal
import entkt.runtime.driver.DatabaseDriver
import entkt.runtime.entity.EntEntity
import entkt.runtime.entity.EntityDescriptor
import entkt.runtime.entity.EntityMapping
import entkt.runtime.hook.BatchActionHook
import entkt.runtime.hook.BatchTransformingHook
import entkt.runtime.mutation.BeforeCreateHookState
import entkt.runtime.mutation.BeforeSaveHookState
import entkt.runtime.mutation.BeforeUpdateHookState
import entkt.runtime.mutation.CreateMutationDraft
import entkt.runtime.mutation.DeleteRuleInput
import entkt.runtime.mutation.UpdateMutationDraft
import entkt.runtime.mutation.UpdatePendingEdges
import entkt.runtime.mutation.UpdateRuleInput
import entkt.runtime.mutation.WriteCandidate
import entkt.runtime.privacy.EntityPrivacyConfig
import entkt.runtime.privacy.PrivacyEvaluator
import entkt.runtime.privacy.PrivacyOperation
import entkt.runtime.query.execution.ReadQueryExecutionHost
import entkt.runtime.query.execution.ReadQueryExecutor
import entkt.runtime.result.EntOperation
import entkt.runtime.rule.EntRuleClient
import entkt.runtime.validation.EntityValidationConfig
import entkt.runtime.validation.ValidationEvaluator

/** Assemble scalar and bulk CREATE from one converter serving both preparation and hook conversion. */
@EntktInternal
fun <
    Viewer : Any,
    RuleClient : EntRuleClient,
    Draft : CreateMutationDraft<Entity>,
    Candidate : WriteCandidate<Entity>,
    Entity : EntEntity<*>,
    BeforeSaveState : BeforeSaveHookState<Entity>,
    BeforeCreateState : BeforeCreateHookState<Entity>,
    Converter,
> buildCreateOperations(
    entity: EntityMapping<Entity>,
    converter: Converter,
    privacy: EntityPrivacyConfig<Viewer, RuleClient, Entity, Candidate, *, *>,
    validation: EntityValidationConfig<RuleClient, Candidate, *, *>,
    beforeSave: List<BatchTransformingHook<BeforeSaveState>>,
    beforeCreate: List<BatchTransformingHook<BeforeCreateState>>,
    afterCreate: List<BatchActionHook<Entity>>,
): CreateMutationOperations<Viewer, RuleClient, Draft, Entity>
    where Converter : CreateMutationConverter<Draft, Candidate, Entity, BeforeCreateState>,
          Converter : CreateMutationHookStateConverter<Viewer, Draft, Entity, BeforeSaveState, BeforeCreateState> {
    val many = buildCreateManyMutationOperation(
        entity = entity,
        converter = converter,
        privacy = privacy,
        validation = validation,
        hookStateConverter = converter,
        beforeSave = beforeSave,
        beforeCreate = beforeCreate,
        afterCreate = afterCreate,
    )
    return CreateMutationOperations(
        single = CreateMutationOperation(many),
        many = many,
    )
}

/** Bind CREATE policy and schema-specific dependencies to the shared scalar/batch implementation. */
@EntktInternal
fun <
    Viewer : Any,
    RuleClient : EntRuleClient,
    Draft : CreateMutationDraft<Entity>,
    Candidate : WriteCandidate<Entity>,
    Entity : EntEntity<*>,
    BeforeSaveState : BeforeSaveHookState<Entity>,
    BeforeCreateState : BeforeCreateHookState<Entity>,
> buildCreateManyMutationOperation(
    entity: EntityMapping<Entity>,
    converter: CreateMutationConverter<Draft, Candidate, Entity, BeforeCreateState>,
    privacy: EntityPrivacyConfig<Viewer, RuleClient, Entity, Candidate, *, *>,
    validation: EntityValidationConfig<RuleClient, Candidate, *, *>,
    hookStateConverter: CreateMutationHookStateConverter<Viewer, Draft, Entity, BeforeSaveState, BeforeCreateState>,
    beforeSave: List<BatchTransformingHook<BeforeSaveState>>,
    beforeCreate: List<BatchTransformingHook<BeforeCreateState>>,
    afterCreate: List<BatchActionHook<Entity>>,
): CreateManyMutationOperation<Viewer, RuleClient, Draft, Candidate, Entity, BeforeSaveState, BeforeCreateState> {
    val createPrivacyEvaluator = PrivacyEvaluator(
        entityName = entity.entityName,
        operation = PrivacyOperation.CREATE,
        rules = privacy.createRules,
    )

    val validationEvaluator = ValidationEvaluator(
        entityName = entity.entityName,
        operation = EntOperation.CREATE,
        rules = validation.createRules,
    )

    val loadPrivacyEvaluator = PrivacyEvaluator(
        entityName = entity.entityName,
        operation = PrivacyOperation.LOAD,
        rules = privacy.loadRules,
    )

    return CreateManyMutationOperation(
        entity = entity,
        converter = converter,
        createPrivacyEvaluator = createPrivacyEvaluator,
        validationEvaluator = validationEvaluator,
        loadPrivacyEvaluator = loadPrivacyEvaluator,
        hookStateConverter = hookStateConverter,
        beforeSave = beforeSave,
        beforeCreate = beforeCreate,
        afterCreate = afterCreate,
    )
}

/** Bind UPDATE policy and hooks with one adapter serving preparation and hook conversion. */
@EntktInternal
fun <
    Viewer : Any,
    RuleClient : EntRuleClient,
    Draft : UpdateMutationDraft<Entity>,
    Entity : EntEntity<*>,
    PendingEdges : UpdatePendingEdges<Entity>,
    BeforeSaveState : BeforeSaveHookState<Entity>,
    BeforeUpdateState : BeforeUpdateHookState<Entity>,
    RuleInput : UpdateRuleInput<Entity>,
    Adapter,
> buildUpdateOperation(
    entity: EntityMapping<Entity>,
    privacy: EntityPrivacyConfig<Viewer, RuleClient, Entity, *, RuleInput, *>,
    validation: EntityValidationConfig<RuleClient, *, RuleInput, *>,
    adapter: Adapter,
    beforeSave: List<BatchTransformingHook<BeforeSaveState>>,
    beforeUpdate: List<BatchTransformingHook<BeforeUpdateState>>,
    afterUpdate: List<BatchActionHook<Entity>>,
): MutationOperation<RuleClient, UpdateMutationInput<Viewer, Draft>, Entity>
    where Adapter : UpdateMutationAdapter<Draft, Entity, PendingEdges, BeforeUpdateState, RuleInput>,
          Adapter : UpdateMutationHookStateConverter<Viewer, Draft, Entity, PendingEdges, BeforeSaveState, BeforeUpdateState> {
    val updatePrivacyEvaluator = PrivacyEvaluator(
        entityName = entity.entityName,
        operation = PrivacyOperation.UPDATE,
        rules = privacy.updateRules,
    )

    val validationEvaluator = ValidationEvaluator(
        entityName = entity.entityName,
        operation = EntOperation.UPDATE,
        rules = validation.updateRules,
    )

    val loadPrivacyEvaluator = PrivacyEvaluator(
        entityName = entity.entityName,
        operation = PrivacyOperation.LOAD,
        rules = privacy.loadRules,
    )

    val hooks = UpdateMutationHooks(
        converter = adapter,
        beforeSave = beforeSave,
        beforeUpdate = beforeUpdate,
        afterUpdate = afterUpdate,
    )

    return UpdateMutationOperation(
        entity = entity,
        updatePrivacyEvaluator = updatePrivacyEvaluator,
        validationEvaluator = validationEvaluator,
        loadPrivacyEvaluator = loadPrivacyEvaluator,
        adapter = adapter,
        hooks = hooks,
    )
}

/** Construct one scalar DELETE operation with its own bound evaluators. */
@EntktInternal
fun <
    Viewer : Any,
    RuleClient : EntRuleClient,
    Entity : EntEntity<*>,
    Candidate : WriteCandidate<Entity>,
> buildDeleteMutationOperation(
    entity: EntityDescriptor<Entity, *>,
    callbacks: DeleteMutationCallbacks<Entity, Candidate>,
    privacy: EntityPrivacyConfig<Viewer, RuleClient, *, *, *, DeleteRuleInput<Entity, Candidate>>,
    validation: EntityValidationConfig<RuleClient, *, *, DeleteRuleInput<Entity, Candidate>>,
    beforeDelete: List<BatchActionHook<Entity>>,
    afterDelete: List<BatchActionHook<Entity>>,
): DeleteMutationOperation<Viewer, RuleClient, Entity, Candidate> {
    val privacyEvaluator = PrivacyEvaluator(
        entityName = entity.entityName,
        operation = PrivacyOperation.DELETE,
        rules = privacy.deleteRules,
    )
    val validationEvaluator = ValidationEvaluator(
        entityName = entity.entityName,
        operation = EntOperation.DELETE,
        rules = validation.deleteRules,
    )

    return DeleteMutationOperation(
        entity = entity,
        callbacks = callbacks,
        privacyEvaluator = privacyEvaluator,
        validationEvaluator = validationEvaluator,
        beforeDelete = beforeDelete,
        afterDelete = afterDelete,
    )
}

/** Construct one bulk DELETE operation with its own bound evaluators and candidate query executor. */
@EntktInternal
fun <
    Viewer : Any,
    RuleClient : EntRuleClient,
    Entity : EntEntity<*>,
    Candidate : WriteCandidate<Entity>,
> buildDeleteManyMutationOperation(
    entity: EntityDescriptor<Entity, *>,
    callbacks: DeleteMutationCallbacks<Entity, Candidate>,
    privacy: EntityPrivacyConfig<Viewer, RuleClient, *, *, *, DeleteRuleInput<Entity, Candidate>>,
    validation: EntityValidationConfig<RuleClient, *, *, DeleteRuleInput<Entity, Candidate>>,
    driver: DatabaseDriver,
    readExecutionHost: ReadQueryExecutionHost<Viewer>,
    beforeDelete: List<BatchActionHook<Entity>>,
    afterDelete: List<BatchActionHook<Entity>>,
): DeleteManyMutationOperation<Viewer, RuleClient, Entity, Candidate> {
    val privacyEvaluator = PrivacyEvaluator(
        entityName = entity.entityName,
        operation = PrivacyOperation.DELETE,
        rules = privacy.deleteRules,
    )
    val validationEvaluator = ValidationEvaluator(
        entityName = entity.entityName,
        operation = EntOperation.DELETE,
        rules = validation.deleteRules,
    )

    return DeleteManyMutationOperation(
        entity = entity,
        callbacks = callbacks,
        privacyEvaluator = privacyEvaluator,
        validationEvaluator = validationEvaluator,
        readQueryExecutor = ReadQueryExecutor(driver, readExecutionHost),
        beforeDelete = beforeDelete,
        afterDelete = afterDelete,
    )
}
