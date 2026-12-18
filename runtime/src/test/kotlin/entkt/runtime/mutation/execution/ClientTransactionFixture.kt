@file:OptIn(entkt.query.EntktInternal::class)

package entkt.runtime.mutation.execution

import entkt.runtime.result.ClientTransactionBinding
import entkt.runtime.result.TransactionCoordinator
import entkt.runtime.result.TransactionExecutionGuard

/** The binding of a test's client, either root or inside a transaction whose recorded failures the test can read. */
internal class ClientTransactionFixture(inTransaction: Boolean) {
    private val guard = TransactionExecutionGuard()
    private val coordinator: TransactionCoordinator?
    val binding: ClientTransactionBinding

    init {
        if (inTransaction) {
            coordinator = TransactionCoordinator()
            binding = ClientTransactionBinding(guard, guard.enterTransaction(), coordinator)
        } else {
            coordinator = null
            binding = ClientTransactionBinding(guard, token = null, coordinator = null)
        }
    }

    /** The failures recorded on the client's transaction, in order. A root client has no transaction to ask. */
    fun recordedFailures(): List<Exception> {
        val transactionCoordinator = checkNotNull(coordinator) { "A root client has no transaction to record on" }

        return transactionCoordinator.recordedFailures()
    }

    /** Open a transaction on this thread, as when the root client's own withTransaction block is running. */
    fun openTransactionOnThisThread() {
        check(coordinator == null) { "The client is already inside a transaction" }

        guard.enterTransaction()
    }
}
