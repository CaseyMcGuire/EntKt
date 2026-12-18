@file:OptIn(entkt.query.EntktInternal::class)

package entkt.runtime.result

import entkt.query.EntktInternal
import entkt.runtime.driver.DatabaseDriver
import entkt.runtime.driver.IsolationLevel
import java.util.WeakHashMap

/** Ties a generated client to its root driver's transaction guard and, inside a transaction, to that transaction. */
@EntktInternal
class ClientTransactionBinding internal constructor(
    private val guard: TransactionExecutionGuard,
    private val token: TransactionExecutionToken?,
    private val coordinator: TransactionCoordinator?,
) {
    companion object {
        // Weak keys, so that a guard does not keep an application's driver alive.
        private val driverToGuard = WeakHashMap<DatabaseDriver, TransactionExecutionGuard>()

        /** The binding of a client that is not inside a transaction. Every root client on [driver] shares one guard. */
        fun forRootClient(driver: DatabaseDriver): ClientTransactionBinding {
            val guard = synchronized(driverToGuard) {
                driverToGuard.getOrPut(driver) { TransactionExecutionGuard() }
            }

            return ClientTransactionBinding(guard, token = null, coordinator = null)
        }
    }

    /** Throw when a transaction is open on this thread and this client is not the one bound to it. */
    fun checkClientOperation() {
        guard.checkClientOperation(token)
    }

    /** Mark this client's transaction rollback-only. A root client has no transaction, so it records nothing. */
    fun recordMutationFailure(exception: EntMutationException) {
        coordinator?.recordFailure(exception)
    }

    /** Run [block] in a transaction on [driver], with the client that [buildTransactionClient] makes for it. */
    fun <Client, Result> runTransaction(
        driver: DatabaseDriver,
        isolation: IsolationLevel?,
        buildTransactionClient: (DatabaseDriver, ClientTransactionBinding) -> Client,
        block: TransactionScope.(Client) -> Result,
    ): TransactionResult<Result> {
        val transactionToken = guard.enterTransaction()

        return try {
            runEntTransaction(
                driver = driver,
                makeTxClient = { transactionDriver, transactionCoordinator ->
                    val transactionBinding = ClientTransactionBinding(guard, transactionToken, transactionCoordinator)
                    buildTransactionClient(transactionDriver, transactionBinding)
                },
                isolation = isolation,
                block = block,
            )
        } finally {
            guard.exitTransaction(transactionToken)
        }
    }
}
