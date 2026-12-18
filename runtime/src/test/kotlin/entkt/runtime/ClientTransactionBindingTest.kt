@file:OptIn(entkt.query.EntktInternal::class)

package entkt.runtime

import entkt.runtime.driver.DatabaseDriver
import entkt.runtime.driver.DriverTransactionResult
import entkt.runtime.driver.IsolationLevel
import entkt.runtime.driver.NoopDriver
import entkt.runtime.result.ClientTransactionBinding
import entkt.runtime.result.EntUnexpectedMutationException
import entkt.runtime.result.MutationWriteState
import entkt.runtime.result.NestedTransactionUnsupportedException
import entkt.runtime.result.RootOperationInsideTransactionException
import entkt.runtime.result.TransactionFailureState
import entkt.runtime.result.TransactionResult
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertSame

class ClientTransactionBindingTest {
    /** A root driver whose transactions run on a second driver that reports itself as in a transaction. */
    private class RootDriver : DatabaseDriver by NoopDriver {
        private val transactionDriver = object : DatabaseDriver by NoopDriver {
            override val inTransaction: Boolean = true
        }
        var commits = 0
        var rollbacks = 0

        override val inTransaction: Boolean = false

        override fun <Result> withTransaction(
            isolation: IsolationLevel?,
            block: (DatabaseDriver) -> Result,
        ): DriverTransactionResult<Result> {
            return try {
                val result = block(transactionDriver)
                commits++
                DriverTransactionResult.Success(result)
            } catch (e: Exception) {
                rollbacks++
                DriverTransactionResult.Failed(e, TransactionFailureState.NotCommitted)
            }
        }
    }

    /** Run [block] in a transaction of [root], with the transaction's binding standing in for its client. */
    private fun <Result> runTransaction(
        root: ClientTransactionBinding,
        driver: RootDriver,
        block: (ClientTransactionBinding) -> Result,
    ): TransactionResult<Result> {
        return root.runTransaction(
            driver = driver,
            isolation = null,
            buildTransactionClient = { _, transactionBinding -> transactionBinding },
            block = { transactionBinding -> block(transactionBinding) },
        )
    }

    @Test
    fun `while a transaction is open only its own client may operate on that driver`() {
        val driver = RootDriver()
        val root = ClientTransactionBinding.forRootClient(driver)
        val otherRootOnSameDriver = ClientTransactionBinding.forRootClient(driver)
        val rootOnAnotherDriver = ClientTransactionBinding.forRootClient(RootDriver())

        val result = runTransaction(root, driver) { transaction ->
            transaction.checkClientOperation()
            rootOnAnotherDriver.checkClientOperation()
            assertFailsWith<RootOperationInsideTransactionException> { root.checkClientOperation() }
            assertFailsWith<RootOperationInsideTransactionException> { otherRootOnSameDriver.checkClientOperation() }
            assertFailsWith<NestedTransactionUnsupportedException> { runTransaction(root, driver) { } }
            "done"
        }

        assertEquals(TransactionResult.Success("done"), result)
        root.checkClientOperation()
        otherRootOnSameDriver.checkClientOperation()
    }

    @Test
    fun `a transaction that fails still lets the next one start`() {
        val driver = RootDriver()
        val root = ClientTransactionBinding.forRootClient(driver)
        val blockFailure = IllegalStateException("block failed")

        val failed = runTransaction<Unit>(root, driver) { throw blockFailure }
        val next = runTransaction(root, driver) { "next" }

        assertSame(blockFailure, assertIs<TransactionResult.Failed>(failed).exception)
        assertEquals(TransactionResult.Success("next"), next)
        root.checkClientOperation()
    }

    @Test
    fun `a mutation failure recorded on a transaction's client rolls that transaction back`() {
        val driver = RootDriver()
        val root = ClientTransactionBinding.forRootClient(driver)
        val failure = EntUnexpectedMutationException(MutationWriteState.NotPersisted, IllegalStateException("ignored"))

        // A root client has no transaction, so its record changes nothing for the transaction that follows.
        root.recordMutationFailure(failure)
        val unaffected = runTransaction(root, driver) { "committed" }
        val rolledBack = runTransaction(root, driver) { transaction ->
            transaction.recordMutationFailure(failure)
            "returned normally"
        }

        assertEquals(TransactionResult.Success("committed"), unaffected)
        assertSame(failure, assertIs<TransactionResult.Failed>(rolledBack).exception)
        assertEquals(1, driver.commits)
        assertEquals(1, driver.rollbacks)
    }
}
