@file:OptIn(entkt.query.EntktInternal::class)

package entkt.runtime.mutation.execution

import entkt.query.EntktInternal
import entkt.query.Predicate
import entkt.runtime.entity.EntEntity
import entkt.runtime.entity.EntityDescriptor
import entkt.runtime.hook.BatchActionHook
import entkt.runtime.hook.runActionHooks
import entkt.runtime.mutation.DeleteRuleInput
import entkt.runtime.mutation.WriteCandidate
import entkt.runtime.privacy.PrivacyEvaluator
import entkt.runtime.privacy.ViewerContext
import entkt.runtime.query.EntityQuery
import entkt.runtime.query.QuerySource
import entkt.runtime.query.ReadOperation
import entkt.runtime.query.execution.ReadQueryExecutor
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

/** Select, authorize, and persist one atomic DELETE batch with correlated acknowledgements. */
@EntktInternal
class DeleteManyMutationOperation<Viewer : Any, RuleClient : EntRuleClient, Entity : EntEntity<*>, Candidate : WriteCandidate<Entity>>(
    private val entity: EntityDescriptor<Entity, *>,
    private val converter: DeleteMutationConverter<Entity, Candidate>,
    private val privacyEvaluator:
        PrivacyEvaluator<Viewer, RuleClient, DeleteRuleInput<Entity, Candidate>>,
    private val validationEvaluator:
        ValidationEvaluator<RuleClient, DeleteRuleInput<Entity, Candidate>>,
    private val readQueryExecutor: ReadQueryExecutor<Viewer, Entity>,
    private val beforeDelete: List<BatchActionHook<Entity>>,
    private val afterDelete: List<BatchActionHook<Entity>>,
) : MutationOperation<RuleClient, DeleteManyMutationInput<Viewer, Entity>, Int> {
    override fun requirements(input: DeleteManyMutationInput<Viewer, Entity>): MutationRequirements =
        MutationRequirements(
            operationName = "${entity.entityName} deleteMany",
            multiWrite = true,
            requiresAtomicTransaction = true,
        )

    override fun run(
        execution: MutationExecution,
        ruleClient: RuleClient,
        input: DeleteManyMutationInput<Viewer, Entity>,
    ): MutationCompletion<Int> = MutationCompletion.Ready(
        deleteMany(execution, ruleClient, input.viewerContext, input.predicates),
    )

    /** Execute DELETE selection, lifecycle phases, and correlated persistence in an active transaction. */
    private fun deleteMany(
        execution: MutationExecution,
        ruleClient: RuleClient,
        viewerContext: ViewerContext<Viewer>,
        predicates: List<Predicate<Entity>>,
    ): Int {
        val selection = selectMany(execution, viewerContext, predicates)
        val entities = selection.entities.toList()
        if (entities.isEmpty()) return 0

        val ruleInputs = entities.map { entity ->
            DeleteRuleInput(entity, converter.toCandidate(entity))
        }
        evaluatePrivacy(execution, viewerContext, ruleClient, ruleInputs)
        evaluateValidation(execution, ruleClient, ruleInputs)
        runActionHooks(entities, beforeDelete)

        val approvedIds = entities.map { it.id }
        execution.markWritePending()
        val deletedIds = try {
            execution.driver.deleteManyByIds(
                table = entity.table,
                idColumn = entity.idColumn,
                ids = approvedIds,
                predicates = selection.effectivePredicates,
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            val classified = classifyDriverFailure(
                execution,
                e,
                MutationWriteState.TransactionPending,
            )
            val reported = if (
                !execution.isOwnedTransaction &&
                approvedIds.size > 1 &&
                classified.writeState == MutationWriteState.NotPersisted
            ) {
                EntUnexpectedMutationException(MutationWriteState.TransactionPending, classified)
            } else {
                classified
            }
            execution.reject(reported)
        }

        val deletedIdSnapshot = deletedIds.toList()
        val approvedIdSet = approvedIds.toSet()
        val deletedIdSet = deletedIdSnapshot.toSet()
        check(
            deletedIdSnapshot.size == deletedIdSet.size &&
                deletedIdSet.all { it in approvedIdSet },
        ) {
            "DatabaseDriver.deleteManyByIds returned duplicate or unapproved IDs"
        }
        val deletedEntities = entities.filter { it.id in deletedIdSet }
        check(deletedEntities.size == deletedIdSnapshot.size) {
            "DatabaseDriver.deleteManyByIds acknowledgement could not be correlated to candidates"
        }
        runActionHooks(deletedEntities, afterDelete)
        return deletedIdSnapshot.size
    }

    /** Resolve and execute one raw DELETE_CANDIDATES query without applying LOAD privacy. */
    private fun selectMany(
        execution: MutationExecution,
        viewerContext: ViewerContext<Viewer>,
        predicates: List<Predicate<Entity>>,
    ): DeleteSelection<Entity> {
        val query = EntityQuery(
            entity = entity,
            source = QuerySource.Root(),
            predicates = predicates,
            orderBy = emptyList(),
            limit = null,
            offset = null,
            edges = emptyList(),
        )
        val querySpec = readQueryExecutor.resolveEntityQuery(
            viewerContext = viewerContext,
            query = query,
            operation = ReadOperation.DELETE_CANDIDATES,
        )
        val effectivePredicates = querySpec.predicates.toList()
        val rows = execution.driver.query(
            entity.table,
            effectivePredicates,
            emptyList(),
            null,
            null,
        )
        return DeleteSelection(
            entities = rows.map(entity::decode),
            effectivePredicates = effectivePredicates,
        )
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
