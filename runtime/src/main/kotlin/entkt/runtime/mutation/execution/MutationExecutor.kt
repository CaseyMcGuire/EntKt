@file:OptIn(entkt.query.EntktInternal::class)

package entkt.runtime.mutation.execution

import entkt.query.EntktInternal
import entkt.runtime.driver.DatabaseDriver
import entkt.runtime.mutation.TransactionRequiredException
import entkt.runtime.mutation.TransactionRequirement
import entkt.runtime.result.ClientTransactionBinding
import entkt.runtime.result.EntMutationException
import entkt.runtime.result.EntMutationPrivacyDeniedException
import entkt.runtime.result.EntOperation
import entkt.runtime.result.MutationResult
import entkt.runtime.result.MutationWriteState
import entkt.runtime.result.TransactionResult
import entkt.runtime.rule.EntRuleClient
import java.util.concurrent.CancellationException

/** Executes typed operations inside the shared transaction and failure boundary. */
@EntktInternal
class MutationExecutor(
    private val driver: DatabaseDriver,
    private val transactionRequirement: TransactionRequirement,
    private val transactionBinding: ClientTransactionBinding,
) {
    /**
     * Check application policy, establish the operation's transaction scope, and resolve its
     * completion. Owned-transaction wiring must select the corresponding transaction-bound
     * operation and supply its read client alongside the transaction's driver.
     */
    fun <RuleClient : EntRuleClient, Input, Result> execute(
        operation: MutationOperation<RuleClient, Input, Result>,
        input: Input,
        ruleClient: RuleClient,
        ownedTransaction: ((
            Input,
            MutationCompletionCapture,
        ) -> TransactionResult<MutationCompletion<Result>>)? = null,
    ): MutationResult<Result> = capture(isOwnedTransaction = false) { execution ->
        val requirements = operation.requirements(input)
        transactionBinding.checkClientOperation()
        checkTransactionRequirement(requirements, execution.inTransaction)
        if (requirements.requiresAtomicTransaction && !execution.inTransaction) {
            val runOwnedTransaction = checkNotNull(ownedTransaction) {
                "${requirements.operationName} requires owned-transaction wiring"
            }
            executeOwned(execution, input, runOwnedTransaction)
        } else {
            complete(operation.run(execution, ruleClient, input), execution.writeState)
        }
    }

    /**
     * Run after the outer executor has checked application policy and selected a transaction.
     * Lifecycle failures remain Failed so generated wiring can apply orRollback(). Return
     * failures remain neutral until the enclosing transaction determines the write outcome.
     */
    fun <RuleClient : EntRuleClient, Input, Result> executeInOwnedTransactionForInternalUse(
        operation: MutationOperation<RuleClient, Input, Result>,
        input: Input,
        ruleClient: RuleClient,
        completionCapture: MutationCompletionCapture,
    ): MutationResult<MutationCompletion<Result>> = capture(isOwnedTransaction = true) { execution ->
        check(execution.inTransaction) { "Owned mutation execution requires a transaction-scoped driver" }
        val completion = operation.run(execution, ruleClient, input)
        completionCapture.record(completion, execution.writeState)
        MutationResult.Success(completion)
    }

    /** Throw when the client's [TransactionRequirement] demands a transaction and this write has none. */
    private fun checkTransactionRequirement(requirements: MutationRequirements, inTransaction: Boolean) {
        if (inTransaction) {
            return
        }

        val isTransactionRequired = when (transactionRequirement) {
            TransactionRequirement.Optional -> false
            TransactionRequirement.RequiredForMultiWrite -> requirements.multiWrite
            TransactionRequirement.RequiredForAllWrites -> true
        }
        if (isTransactionRequired) {
            throw TransactionRequiredException(
                "${requirements.operationName} requires a transaction-scoped client " +
                    "(TransactionRequirement.${transactionRequirement.name})",
            )
        }
    }

    private fun <Input, Result> executeOwned(
        execution: MutationExecution,
        input: Input,
        ownedTransaction: (Input, MutationCompletionCapture) -> TransactionResult<MutationCompletion<Result>>,
    ): MutationResult<Result> {
        val completionCapture = MutationCompletionCapture()
        return when (val transaction = ownedTransaction(input, completionCapture)) {
            is TransactionResult.Success -> {
                execution.writeState = if (completionCapture.writeState == MutationWriteState.NotPersisted) {
                    MutationWriteState.NotPersisted
                } else {
                    MutationWriteState.Committed
                }
                complete(transaction.value, execution.writeState)
            }
            is TransactionResult.Failed -> fail(MutationTransactionFailure.classify(transaction, completionCapture))
        }
    }

    /** Assign a return failure the write state established by its enclosing execution boundary. */
    private fun <Result> complete(
        completion: MutationCompletion<Result>,
        writeState: MutationWriteState,
    ): MutationResult<Result> = when (completion) {
        is MutationCompletion.Ready -> MutationResult.Success(completion.value)
        is MutationCompletion.ReturnDenied -> fail(
            EntMutationPrivacyDeniedException(
                writeState = writeState,
                entityType = completion.denial.entityType,
                operation = EntOperation.LOAD,
                entityKey = completion.denial.entityKey,
                reason = completion.denial.reason,
            ),
        )
        is MutationCompletion.ReturnFailed -> fail(mutationFailure(writeState, completion.cause))
    }

    private fun <Result> capture(
        isOwnedTransaction: Boolean,
        block: (MutationExecution) -> MutationResult<Result>,
    ): MutationResult<Result> {
        var execution: MutationExecution? = null
        return try {
            val inTransaction = driver.inTransaction
            val currentExecution = MutationExecution(
                driver = driver,
                successfulWriteState = if (inTransaction) {
                    MutationWriteState.TransactionPending
                } else {
                    MutationWriteState.Committed
                },
                isOwnedTransaction = isOwnedTransaction,
            )
            execution = currentExecution
            block(currentExecution)
        } catch (e: CancellationException) {
            throw e
        } catch (e: MutationExecution.Rejected) {
            fail(e.exception)
        } catch (e: Exception) {
            fail(
                mutationFailure(
                    execution?.writeState ?: MutationWriteState.NotPersisted,
                    e,
                ),
            )
        }
    }

    private fun fail(exception: EntMutationException): MutationResult<Nothing> {
        transactionBinding.recordMutationFailure(exception)
        return MutationResult.failedForInternalUse(exception)
    }
}
