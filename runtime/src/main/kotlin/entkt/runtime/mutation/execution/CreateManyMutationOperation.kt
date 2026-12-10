@file:OptIn(entkt.query.EntktInternal::class)

package entkt.runtime.mutation.execution

import entkt.query.EntktInternal
import entkt.runtime.entity.EntEntity
import entkt.runtime.entity.EntityMapping
import entkt.runtime.hook.BatchActionHook
import entkt.runtime.hook.BatchTransformingHook
import entkt.runtime.hook.MutationBatch
import entkt.runtime.hook.runActionHooks
import entkt.runtime.hook.runTransformingHooks
import entkt.runtime.mutation.BeforeCreateHookState
import entkt.runtime.mutation.BeforeSaveHookState
import entkt.runtime.mutation.CreateMutationDraft
import entkt.runtime.mutation.PreparedCreate
import entkt.runtime.mutation.WriteCandidate
import entkt.runtime.privacy.CreatePrivacyEvaluator
import entkt.runtime.privacy.ViewerContext
import entkt.runtime.result.EntMutationPrivacyDeniedException
import entkt.runtime.result.EntOperation
import entkt.runtime.result.EntUnexpectedMutationException
import entkt.runtime.result.EntValidationException
import entkt.runtime.result.EntityKey
import entkt.runtime.result.MutationWriteState
import entkt.runtime.result.PrivacyDenial
import entkt.runtime.result.toValidationViolation
import entkt.runtime.rule.EntRuleClient
import entkt.runtime.validation.ValidationEvaluator
import entkt.runtime.validation.ValidationRuleContext
import java.util.concurrent.CancellationException

/**
 * Executes the ordered-batch CREATE algorithm using schema-specific converters.
 *
 * A create runs before hooks, validates required inputs, resolves the final hook states,
 * validates resolved fields, evaluates CREATE privacy, evaluates CREATE
 * validation, persists the rows, runs after hooks, and then applies
 * returned-entity LOAD privacy when the terminal exposes entities.
 */
@EntktInternal
class CreateManyMutationOperation<
    Viewer : Any,
    RuleClient : EntRuleClient,
    Draft : CreateMutationDraft<Entity>,
    Candidate : WriteCandidate<Entity>,
    Entity : EntEntity<*>,
    BeforeSaveState : BeforeSaveHookState<Entity>,
    BeforeCreateState : BeforeCreateHookState<Entity>,
    >(
    private val mutationRuntime: MutationRuntime<Viewer>,
    private val entity: EntityMapping<Entity>,
    private val converter: CreateMutationConverter<Draft, Candidate, Entity, BeforeCreateState>,
    private val privacyEvaluator: CreatePrivacyEvaluator<Viewer, RuleClient, Candidate>,
    private val validationEvaluator: ValidationEvaluator<RuleClient, Candidate>,
    private val hookStateConverter:
        CreateMutationHookStateConverter<Viewer, Draft, Entity, BeforeSaveState, BeforeCreateState>,
    private val beforeSave: List<BatchTransformingHook<BeforeSaveState>>,
    private val beforeCreate: List<BatchTransformingHook<BeforeCreateState>>,
    private val afterCreate: List<BatchActionHook<Entity>>,
) : MutationOperation<RuleClient, CreateManyMutationInput<Viewer, Draft>, List<Entity>> {
    internal val entityName: String get() = entity.entityName

    override fun requirements(input: CreateManyMutationInput<Viewer, Draft>): MutationRequirements =
        MutationRequirements(
            operationName = "${entity.entityName} createMany",
            multiWrite = input.blocks.size > 1,
            requiresAtomicTransaction = input.blocks.isNotEmpty(),
        )

    override fun run(
        execution: MutationExecution,
        ruleClient: RuleClient,
        input: CreateManyMutationInput<Viewer, Draft>,
    ): MutationCompletion<List<Entity>> {
        if (input.blocks.isEmpty()) return MutationCompletion.Ready(emptyList())
        val drafts = input.blocks.map { block -> input.newDraft().apply(block) }
        return createBatch(
            execution = execution,
            ruleClient = ruleClient,
            viewerContext = input.viewerContext,
            drafts = drafts,
            persistence = CreatePersistence.Many,
            checkReturnedEntityPrivacy = true,
        )
    }

    /** Run the same ordered phases for scalar and bulk terminals. */
    internal fun createBatch(
        execution: MutationExecution,
        ruleClient: RuleClient,
        viewerContext: ViewerContext<Viewer>,
        drafts: List<Draft>,
        persistence: CreatePersistence,
        checkReturnedEntityPrivacy: Boolean,
    ): MutationCompletion<List<Entity>> {
        val created = runCreateLifecycle(
            attempt = execution,
            ruleClient = ruleClient,
            viewerContext = viewerContext,
            drafts = drafts,
            persistence = persistence,
            promoteDriverNotPersisted = persistence == CreatePersistence.Many && !execution.isOwnedTransaction,
        )
        return if (checkReturnedEntityPrivacy) {
            evaluateReturnedEntityPrivacy(viewerContext, created, entity)
        } else {
            MutationCompletion.Ready(created)
        }
    }

    /** Run every scalar or batch create phase in lifecycle order. */
    private fun runCreateLifecycle(
        attempt: MutationExecution,
        ruleClient: RuleClient,
        viewerContext: ViewerContext<Viewer>,
        drafts: List<Draft>,
        persistence: CreatePersistence,
        promoteDriverNotPersisted: Boolean,
    ): List<Entity> {
        val beforeSaveStates = runTransformingHooks(
            lifecycle = "$entityName.beforeSave",
            states = MutationBatch.from(drafts.map(hookStateConverter::toBeforeSaveState)),
            hooks = beforeSave,
        )
        val beforeCreateStates = beforeSaveStates.mapStatesIndexed { index, beforeSaveState ->
            hookStateConverter.toBeforeCreateState(
                viewerContext = viewerContext,
                draft = drafts[index],
                beforeSaveState = beforeSaveState,
            )
        }
        val finalHookStates = runTransformingHooks(
            lifecycle = "$entityName.beforeCreate",
            states = beforeCreateStates,
            hooks = beforeCreate,
        )

        rejectRequiredInputViolations(
            attempt = attempt,
            states = finalHookStates,
            entityName = entityName,
        )
        val resolvedCreates = finalHookStates.mapIndexed { index, state ->
            converter.resolve(drafts[index], state)
        }
        rejectFieldViolations(
            attempt = attempt,
            entityName = entityName,
            prepared = resolvedCreates,
        )
        evaluateCreatePrivacy(
            attempt = attempt,
            entityName = entityName,
            prepared = resolvedCreates,
            viewerContext = viewerContext,
            ruleClient = ruleClient,
        )
        evaluateCreateValidation(
            attempt = attempt,
            context = ValidationRuleContext(ruleClient),
            entityName = entityName,
            prepared = resolvedCreates,
        )

        val createdEntities = persistCreates(
            attempt = attempt,
            prepared = resolvedCreates,
            entity = entity,
            persistence = persistence,
            promoteDriverNotPersisted = promoteDriverNotPersisted,
        )
        runActionHooks(createdEntities, afterCreate)

        return createdEntities
    }

    /** Reject missing required inputs before resolution evaluates defaults. */
    private fun rejectRequiredInputViolations(
        attempt: MutationExecution,
        states: List<BeforeCreateState>,
        entityName: String,
    ) {
        for (state in states) {
            val violations = converter.requiredInputViolations(state)
            if (violations.isNotEmpty()) {
                attempt.reject(
                    EntValidationException(
                        entityType = entityName,
                        operation = EntOperation.CREATE,
                        violations = violations,
                    ),
                )
            }
        }
    }

    /** Reject invalid storage shape before CREATE privacy sees candidates. */
    private fun rejectFieldViolations(
        attempt: MutationExecution,
        entityName: String,
        prepared: List<PreparedCreate<Candidate>>,
    ) {
        for (create in prepared) {
            val violations = converter.fieldViolations(create.candidate)
            if (violations.isNotEmpty()) {
                attempt.reject(
                    EntValidationException(
                        entityType = entityName,
                        operation = EntOperation.CREATE,
                        violations = violations,
                    ),
                )
            }
        }
    }

    /** Reject the entire create operation when any candidate is denied. */
    private fun evaluateCreatePrivacy(
        attempt: MutationExecution,
        entityName: String,
        prepared: List<PreparedCreate<Candidate>>,
        viewerContext: ViewerContext<Viewer>,
        ruleClient: RuleClient,
    ) {
        val candidates = prepared.map { create -> create.candidate }
        val evaluation = privacyEvaluator.evaluate(
            viewerContext = viewerContext,
            client = ruleClient,
            candidates = candidates,
        )
        val firstDenial = evaluation.findFirstDeniedOutcome()
        if (firstDenial == null) {
            return
        }

        attempt.reject(
            EntMutationPrivacyDeniedException(
                writeState = MutationWriteState.NotPersisted,
                entityType = entityName,
                operation = EntOperation.CREATE,
                entityKey = null,
                reason = firstDenial.reason,
            ),
        )
    }

    /** Reject the entire create operation when any candidate is invalid. */
    private fun evaluateCreateValidation(
        attempt: MutationExecution,
        context: ValidationRuleContext<RuleClient>,
        entityName: String,
        prepared: List<PreparedCreate<Candidate>>,
    ) {
        val candidates = prepared.map { create -> create.candidate }
        val violationsPerCandidate = validationEvaluator.evaluate(context, candidates)
        val firstViolations = violationsPerCandidate.firstOrNull { violations -> violations.isNotEmpty() }
        if (firstViolations == null) {
            return
        }

        attempt.reject(
            EntValidationException(
                entityType = entityName,
                operation = EntOperation.CREATE,
                violations = firstViolations.map { violation -> violation.toValidationViolation() },
            ),
        )
    }

    /** Persist prepared rows with the scalar or batch driver primitive. */
    private fun persistCreates(
        attempt: MutationExecution,
        prepared: List<PreparedCreate<Candidate>>,
        entity: EntityMapping<Entity>,
        persistence: CreatePersistence,
        promoteDriverNotPersisted: Boolean,
    ): List<Entity> {
        val rows = try {
            when (persistence) {
                CreatePersistence.One -> listOf(
                    attempt.driver.insert(entity.table, prepared.single().values),
                )

                CreatePersistence.Many -> {
                    attempt.markWritePending()
                    attempt.driver.insertMany(entity.table, prepared.map { it.values })
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            val fallback = when (persistence) {
                CreatePersistence.One -> MutationWriteState.PersistenceUnknown
                CreatePersistence.Many -> MutationWriteState.TransactionPending
            }
            val classified = attempt.driver.classifyMutationException(
                e,
                entity.entityName,
                EntOperation.CREATE,
            ) ?: EntUnexpectedMutationException(fallback, e)
            val reported = if (
                persistence == CreatePersistence.Many &&
                promoteDriverNotPersisted &&
                prepared.size > 1 &&
                classified.writeState == MutationWriteState.NotPersisted
            ) {
                EntUnexpectedMutationException(
                    MutationWriteState.TransactionPending,
                    classified,
                )
            } else {
                classified
            }
            attempt.reject(reported)
        }

        attempt.markWriteSucceeded()
        check(rows.size == prepared.size) {
            "DatabaseDriver.${if (persistence == CreatePersistence.One) "insert" else "insertMany"} " +
                "contract violation for ${entity.entityName}: expected " +
                "${prepared.size} persisted rows but received ${rows.size}"
        }
        return rows.map(entity::decode)
    }

    /** Evaluate only returned LOAD privacy; lifecycle failures must still reject execution. */
    private fun evaluateReturnedEntityPrivacy(
        viewerContext: ViewerContext<Viewer>,
        created: List<Entity>,
        entity: EntityMapping<Entity>,
    ): MutationCompletion<List<Entity>> = try {
        val denial = returnedEntityDenial(viewerContext, created, entity)
        if (denial == null) {
            MutationCompletion.Ready(created)
        } else {
            MutationCompletion.ReturnDenied(denial)
        }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        MutationCompletion.ReturnFailed(e)
    }

    /** Return the first LOAD denial without assigning a mutation write state. */
    private fun returnedEntityDenial(
        viewerContext: ViewerContext<Viewer>,
        created: List<Entity>,
        entity: EntityMapping<Entity>,
    ): PrivacyDenial? {
        val evaluations = mutationRuntime.evaluate(
            entity = entity,
            viewerContext = viewerContext,
            entities = created,
        )
        check(evaluations.size == created.size) {
            "LOAD privacy returned ${evaluations.size} decisions for " +
                "${created.size} created entities"
        }
        val denied = evaluations.findFirstDeniedOutcome() ?: return null
        return PrivacyDenial(
            entityType = entity.entityName,
            entityKey = EntityKey("id", denied.subject.id),
            reason = denied.reason,
        )
    }
}
