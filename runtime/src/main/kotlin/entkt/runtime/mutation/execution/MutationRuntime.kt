package entkt.runtime.mutation.execution

import entkt.query.EntktInternal
import entkt.runtime.result.EntMutationException

/** The generated client's transaction handling, as [MutationExecutor] calls it. */
@EntktInternal
interface MutationRuntime {
    /** Enforce the configured transaction requirement before lifecycle work begins. */
    fun checkTransactionRequirement(
        operation: String,
        multiWrite: Boolean = false,
    )

    /** Record a returned mutation failure on the current transaction, when one exists. */
    fun recordTransactionMutationFailure(exception: EntMutationException)

}
