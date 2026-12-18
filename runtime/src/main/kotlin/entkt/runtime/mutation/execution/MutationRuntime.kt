package entkt.runtime.mutation.execution

import entkt.query.EntktInternal
import entkt.runtime.result.EntMutationException

/** The generated client's transaction handling, as [MutationExecutor] calls it. */
@EntktInternal
interface MutationRuntime {
    /** Reject a mutation through any client but the one bound to the transaction that is open on this thread. */
    fun checkMutationExecution()

    /** Record a returned mutation failure on the current transaction, when one exists. */
    fun recordTransactionMutationFailure(exception: EntMutationException)

}
