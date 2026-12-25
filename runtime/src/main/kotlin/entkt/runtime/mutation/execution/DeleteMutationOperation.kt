@file:OptIn(entkt.query.EntktInternal::class)

package entkt.runtime.mutation.execution

import entkt.query.EntktInternal
import entkt.runtime.entity.EntEntity
import entkt.runtime.entity.EntityDescriptor
import entkt.runtime.hook.BatchActionHook
import entkt.runtime.hook.runActionHooks
import entkt.runtime.mutation.DeleteRuleInput
import entkt.runtime.mutation.WriteCandidate
import entkt.runtime.privacy.PrivacyEvaluator
import entkt.runtime.privacy.ViewerContext
import entkt.runtime.result.EntMutationPrivacyDeniedException
import entkt.runtime.result.EntOperation
import entkt.runtime.result.EntUnexpectedMutationException
import entkt.runtime.result.EntValidationException
import entkt.runtime.result.EntityKey
import entkt.runtime.result.MutationWriteState
import entkt.runtime.result.toValidationViolation
import entkt.runtime.rule.EntRuleClient
import entkt.runtime.validation.ValidationEvaluator
import entkt.runtime.validation.ValidationRuleContext
import java.util.concurrent.CancellationException

/** Reload, authorize, and idempotently delete one current row. */
@EntktInternal
class DeleteMutationOperation<Viewer : Any, RuleClient : EntRuleClient, Entity : EntEntity<*>, Candidate : WriteCandidate<Entity>>(
    private val entity: EntityDescriptor<Entity, *>,
    private val callbacks: DeleteMutationCallbacks<Entity, Candidate>,
    private val privacyEvaluator:
        PrivacyEvaluator<Viewer, RuleClient, DeleteRuleInput<Entity, Candidate>>,
    private val validationEvaluator:
        ValidationEvaluator<RuleClient, DeleteRuleInput<Entity, Candidate>>,
    private val beforeDelete: List<BatchActionHook<Entity>>,
    private val afterDelete: List<BatchActionHook<Entity>>,
) : MutationOperation<RuleClient, DeleteMutationInput<Viewer>, Boolean> {
    override fun requirements(input: DeleteMutationInput<Viewer>): MutationRequirements =
        MutationRequirements("${entity.entityName} delete")

    override fun run(
        execution: MutationExecution,
        ruleClient: RuleClient,
        input: DeleteMutationInput<Viewer>,
    ): MutationCompletion<Boolean> = MutationCompletion.Ready(
        deleteById(execution, ruleClient, input.viewerContext, input.id),
    )

    /** Reload and idempotently delete one current row. */
    private fun deleteById(
        execution: MutationExecution,
        ruleClient: RuleClient,
        viewerContext: ViewerContext<Viewer>,
        id: Any,
    ): Boolean {
        val row = try {
            execution.driver.byId(entity.table, id)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            execution.reject(classifyDriverFailure(execution, e, MutationWriteState.NotPersisted))
        }
        if (row == null) return false

        return deleteLoaded(
            execution = execution,
            ruleClient = ruleClient,
            viewerContext = viewerContext,
            target = entity.decode(row),
        )
    }

    private fun deleteLoaded(
        execution: MutationExecution,
        ruleClient: RuleClient,
        viewerContext: ViewerContext<Viewer>,
        target: Entity,
    ): Boolean {
        val ruleInputs = listOf(DeleteRuleInput(target, callbacks.toCandidate(target)))
        evaluatePrivacy(execution, viewerContext, ruleClient, ruleInputs)
        evaluateValidation(execution, ruleClient, ruleInputs)
        runActionHooks(listOf(target), beforeDelete)

        val deleted = try {
            execution.driver.delete(entity.table, target.id)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            execution.reject(
                classifyDriverFailure(execution, e, MutationWriteState.PersistenceUnknown),
            )
        }
        if (deleted) {
            execution.markWriteSucceeded()
            runActionHooks(listOf(target), afterDelete)
        }
        return deleted
    }

    private fun evaluatePrivacy(
        execution: MutationExecution,
        viewerContext: ViewerContext<Viewer>,
        ruleClient: RuleClient,
        ruleInputs: List<DeleteRuleInput<Entity, Candidate>>,
    ) {
        val evaluation = privacyEvaluator.evaluate(
            viewerContext = viewerContext,
            client = ruleClient,
            inputs = ruleInputs,
        )
        val denial = evaluation.firstDeniedOrNull() ?: return

        execution.reject(
            EntMutationPrivacyDeniedException(
                writeState = MutationWriteState.NotPersisted,
                entityType = entity.entityName,
                operation = EntOperation.DELETE,
                entityKey = EntityKey("id", denial.subject.entity.id),
                reason = denial.reason,
            ),
        )
    }

    private fun evaluateValidation(
        execution: MutationExecution,
        ruleClient: RuleClient,
        ruleInputs: List<DeleteRuleInput<Entity, Candidate>>,
    ) {
        val violationsPerRuleInput = validationEvaluator.evaluate(ValidationRuleContext(ruleClient), ruleInputs)
        val firstViolations = violationsPerRuleInput.firstOrNull { violations -> violations.isNotEmpty() } ?: return

        execution.reject(
            EntValidationException(
                entityType = entity.entityName,
                operation = EntOperation.DELETE,
                violations = firstViolations.map { violation -> violation.toValidationViolation() },
            ),
        )
    }

    private fun classifyDriverFailure(
        execution: MutationExecution,
        exception: Exception,
        fallback: MutationWriteState,
    ) = execution.driver.classifyMutationException(
        exception,
        entity.entityName,
        EntOperation.DELETE,
    ) ?: EntUnexpectedMutationException(fallback, exception)
}
