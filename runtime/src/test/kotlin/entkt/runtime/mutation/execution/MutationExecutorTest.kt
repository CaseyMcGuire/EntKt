@file:OptIn(entkt.query.EntktInternal::class)

package entkt.runtime.mutation.execution

import entkt.runtime.driver.DatabaseDriver
import entkt.runtime.driver.NoopDriver
import entkt.runtime.mutation.TransactionRequiredException
import entkt.runtime.mutation.TransactionRequirement
import entkt.runtime.result.EntConflictException
import entkt.runtime.result.EntConflictFailure
import entkt.runtime.result.EntDatabaseConflictException
import entkt.runtime.result.EntMutationDatabaseConflictException
import entkt.runtime.result.EntMutationException
import entkt.runtime.result.EntMutationPrivacyDeniedException
import entkt.runtime.result.EntOperation
import entkt.runtime.result.EntUnexpectedMutationException
import entkt.runtime.result.EntityKey
import entkt.runtime.result.MutationResult
import entkt.runtime.result.MutationWriteState
import entkt.runtime.result.PrivacyDenial
import entkt.runtime.result.TransactionFailureState
import entkt.runtime.result.TransactionResult
import entkt.runtime.rule.TestRuleClient
import java.util.concurrent.CancellationException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertSame
import kotlin.test.assertTrue

class MutationExecutorTest {
    @Test
    fun `passes the original input and driver after checking application policy`() {
        val harness = Harness()
        val input = Input("Ada")

        assertEquals(MutationResult.Success("Ada"), harness.execute(input))

        assertEquals(listOf("requirements", "preflight", "run"), harness.events)
        assertSame(input, harness.calls.single().second)
        assertSame(harness.driver, harness.calls.single().first.driver)
        assertSame(harness.ruleClient, harness.ruleClients.single())
        assertFalse(harness.calls.single().first.isOwnedTransaction)
    }

    @Test
    fun `a reusable operation receives the client supplied for each invocation`() {
        val harness = Harness()
        val firstClient = TestRuleClient()
        val secondClient = TestRuleClient()

        assertEquals(
            MutationResult.Success("Ada"),
            harness.executor.execute(harness.operation, Input("Ada"), firstClient),
        )
        assertEquals(
            MutationResult.Success("Grace"),
            harness.executor.execute(harness.operation, Input("Grace"), secondClient),
        )

        assertEquals(2, harness.ruleClients.size)
        assertSame(firstClient, harness.ruleClients[0])
        assertSame(secondClient, harness.ruleClients[1])
    }

    @Test
    fun `application policy rejection precedes the operation and owned transaction`() {
        // The requirement would reject this write as well. The client's own rejection is the one reported.
        val harness = Harness(atomic = true, transactionRequirement = TransactionRequirement.RequiredForAllWrites)
        val denied = IllegalStateException("application transaction required")
        harness.runtime.preflightFailure = denied
        harness.ownedTransaction = { _, _ -> error("must not open a transaction") }

        val failure = unexpected(harness.execute())

        assertSame(denied, failure.cause)
        assertEquals(MutationWriteState.NotPersisted, failure.writeState)
        assertTrue(harness.calls.isEmpty())
        assertSame(failure, harness.runtime.failures.single())
    }

    @Test
    fun `the transaction requirement rejects the writes it covers, outside a transaction only`() {
        // Each row: the client's setting, the write's shape, and whether that write is rejected outside a transaction.
        val cases = listOf(
            RequirementCase(TransactionRequirement.Optional, isMultiWrite = true, isRejected = false),
            RequirementCase(TransactionRequirement.RequiredForMultiWrite, isMultiWrite = false, isRejected = false),
            RequirementCase(TransactionRequirement.RequiredForMultiWrite, isMultiWrite = true, isRejected = true),
            RequirementCase(TransactionRequirement.RequiredForAllWrites, isMultiWrite = false, isRejected = true),
        )

        for (case in cases) {
            // A rejected write is atomic here, so the test also fails if its owned transaction is opened.
            val outside = Harness(
                atomic = case.isRejected,
                multiWrite = case.isMultiWrite,
                transactionRequirement = case.requirement,
            )
            outside.ownedTransaction = { _, _ -> error("must not open a transaction") }
            val inside = Harness(
                inTransaction = true,
                multiWrite = case.isMultiWrite,
                transactionRequirement = case.requirement,
            )

            val outsideResult = outside.execute()
            val insideResult = inside.execute()

            assertEquals(MutationResult.Success("Ada"), insideResult, "$case inside a transaction")
            if (case.isRejected) {
                val failure = unexpected(outsideResult)
                val cause = assertIs<TransactionRequiredException>(failure.cause, "$case")
                assertEquals(
                    "Widget mutation requires a transaction-scoped client " +
                        "(TransactionRequirement.${case.requirement.name})",
                    cause.message,
                )
                assertEquals(MutationWriteState.NotPersisted, failure.writeState)
                assertTrue(outside.calls.isEmpty(), "$case")
                assertSame(failure, outside.runtime.failures.single())
            } else {
                assertEquals(MutationResult.Success("Ada"), outsideResult, "$case outside a transaction")
            }
        }
    }

    @Test
    fun `an existing caller transaction is reused`() {
        val harness = Harness(inTransaction = true, atomic = true, multiWrite = true)
        harness.ownedTransaction = { _, _ -> error("must not nest a transaction") }

        assertEquals(MutationResult.Success("Ada"), harness.execute())

        assertFalse(harness.calls.single().first.isOwnedTransaction)
        assertEquals(1, harness.events.count { it == "preflight" })
    }

    @Test
    fun `owned execution selects the transaction operation and its matching dependencies`() {
        val root = Harness(atomic = true)
        val tx = Harness(inTransaction = true, atomic = true)
        val input = Input("Ada")
        root.bindTransaction(tx)

        assertEquals(MutationResult.Success("Ada"), root.execute(input))

        assertTrue(root.calls.isEmpty())
        assertSame(input, tx.calls.single().second)
        assertSame(tx.driver, tx.calls.single().first.driver)
        assertSame(tx.ruleClient, tx.ruleClients.single())
        assertTrue(root.ruleClients.isEmpty())
        assertTrue(tx.calls.single().first.isOwnedTransaction)
        assertFalse("preflight" in tx.events, "application policy was already checked at the root")
        assertTrue(tx.runtime.failures.isEmpty())
    }

    @Test
    fun `missing owned transaction wiring fails before the operation runs`() {
        val harness = Harness(atomic = true)

        assertEquals(MutationWriteState.NotPersisted, unexpected(harness.execute()).writeState)
        assertTrue(harness.calls.isEmpty())
    }

    @Test
    fun `owned entry rejects an unbound driver before running the operation`() {
        val harness = Harness()

        val result = harness.executeOwned(Input("Ada"), MutationCompletionCapture())

        assertEquals(MutationWriteState.NotPersisted, unexpected(result).writeState)
        assertTrue(harness.calls.isEmpty())
    }

    @Test
    fun `return failures are recorded with the caller transaction write state`() {
        val cause = IllegalStateException("LOAD failed")
        for (completion in listOf(denied(), MutationCompletion.ReturnFailed(cause))) {
            val harness = Harness(inTransaction = true)
            harness.completion = completion

            val failure = failed(harness.execute())

            assertEquals(MutationWriteState.TransactionPending, failure.writeState)
            assertSame(failure, harness.runtime.failures.single())
            if (completion is MutationCompletion.ReturnDenied) {
                assertEquals(EntOperation.LOAD, assertIs<EntMutationPrivacyDeniedException>(failure).operation)
            } else {
                assertSame(cause, failure.cause)
            }
        }
    }

    @Test
    fun `thrown and returned database conflicts retain the mutation boundary write state`() {
        for (inTransaction in listOf(false, true)) {
            for (writes in listOf(false, true)) {
                for (returned in listOf(false, true)) {
                    val cause = databaseConflict()
                    val harness = Harness(inTransaction = inTransaction)
                    harness.writes = writes
                    if (returned) {
                        harness.completion = MutationCompletion.ReturnFailed(cause)
                    } else {
                        harness.runFailure = cause
                    }

                    val result = harness.execute()
                    val failure = assertIs<EntMutationDatabaseConflictException>(failed(result))
                    val expectedState = when {
                        !writes -> MutationWriteState.NotPersisted
                        inTransaction -> MutationWriteState.TransactionPending
                        else -> MutationWriteState.Committed
                    }

                    assertEquals(expectedState, failure.writeState)
                    assertIs<EntConflictFailure>(failure)
                    assertEquals("40001", failure.code)
                    assertSame(cause, failure.cause)
                    assertSame(failure, harness.runtime.failures.single())
                    assertSame(failure, assertFailsWith<EntMutationDatabaseConflictException> { result.getOrThrow() })
                }
            }
        }
    }

    @Test
    fun `a propagated mutation database conflict cannot supply the outer mutation write state`() {
        val cause = databaseConflict()
        val secondary = IllegalStateException("cleanup failed")
        val nested = EntMutationDatabaseConflictException(MutationWriteState.NotPersisted, cause)
        nested.addSuppressed(secondary)
        val harness = Harness()
        harness.runFailure = nested

        val failure = assertIs<EntMutationDatabaseConflictException>(failed(harness.execute()))

        assertEquals(MutationWriteState.Committed, failure.writeState)
        assertSame(cause, failure.cause)
        assertSame(secondary, failure.suppressed.single())
    }

    @Test
    fun `callback failures do not acquire conflict classification from arbitrary causes or foreign mutation claims`() {
        val causes = listOf(
            IllegalStateException("callback wrapper", databaseConflict()),
            conflict(),
        )
        for (cause in causes) {
            val harness = Harness()
            harness.runFailure = cause

            val failure = unexpected(harness.execute())

            assertEquals(MutationWriteState.Committed, failure.writeState)
            assertSame(cause, failure.cause)
        }
    }

    @Test
    fun `owned return failures remain neutral until commit is confirmed`() {
        val cause = IllegalStateException("LOAD failed")
        for (completion in listOf(denied(), MutationCompletion.ReturnFailed(cause))) {
            val root = Harness(atomic = true)
            val tx = Harness(inTransaction = true)
            tx.completion = completion
            root.ownedTransaction = { input, capture ->
                val result = assertIs<MutationResult.Success<MutationCompletion<String>>>(tx.executeOwned(input, capture))
                assertSame(completion, result.value)
                assertTrue(tx.runtime.failures.isEmpty(), "return failures must not mark owned work rollback-only")
                TransactionResult.Success(result.value)
            }

            val failure = failed(root.execute())

            assertEquals(MutationWriteState.Committed, failure.writeState)
            assertSame(failure, root.runtime.failures.single())
            if (completion is MutationCompletion.ReturnDenied) {
                assertEquals(EntityKey("id", 1L), assertIs<EntMutationPrivacyDeniedException>(failure).entityKey)
            } else {
                assertSame(cause, failure.cause)
            }
        }
    }

    @Test
    fun `a no-write completion stays NotPersisted even when its owned transaction commits`() {
        val root = Harness(atomic = true)
        val tx = Harness(inTransaction = true)
        tx.writes = false
        tx.completion = denied()
        root.bindTransaction(tx)

        assertEquals(MutationWriteState.NotPersisted, failed(root.execute()).writeState)
    }

    @Test
    fun `lifecycle rejection fails owned work instead of becoming a neutral return failure`() {
        val root = Harness(atomic = true)
        val tx = Harness(inTransaction = true)
        val rejection = conflict()
        tx.rejection = rejection
        root.bindTransaction(tx)

        assertSame(rejection, failed(root.execute()))
        assertSame(rejection, tx.runtime.failures.single())
    }

    @Test
    fun `confirmed rollback preserves typed NotPersisted failures`() {
        val rejections = listOf(
            conflict(),
            EntMutationDatabaseConflictException(MutationWriteState.NotPersisted, databaseConflict()),
        )
        for (rejection in rejections) {
            val harness = Harness(atomic = true)
            harness.ownedTransaction = { _, _ -> transactionFailure(rejection) }

            assertSame(rejection, failed(harness.execute()))
        }
    }

    @Test
    fun `owned commit conflicts preserve transaction certainty and captured return diagnostics`() {
        val disclosure = IllegalStateException("LOAD failed")
        val completions = listOf(MutationCompletion.Ready("Ada"), denied(), MutationCompletion.ReturnFailed(disclosure))
        for (state in TransactionFailureState.entries) {
            for (completion in completions) {
                val root = Harness(atomic = true)
                val tx = Harness(inTransaction = true)
                val cause = databaseConflict()
                tx.completion = completion
                root.ownedTransaction = { input, capture ->
                    assertIs<MutationResult.Success<*>>(tx.executeOwned(input, capture))
                    transactionFailure(cause, state)
                }

                val failure = assertIs<EntMutationDatabaseConflictException>(failed(root.execute()))
                val expectedState = if (state == TransactionFailureState.NotCommitted) {
                    MutationWriteState.NotPersisted
                } else {
                    MutationWriteState.PersistenceUnknown
                }

                assertEquals(expectedState, failure.writeState)
                assertEquals("40001", failure.code)
                assertSame(cause, failure.cause)
                assertSame(failure, root.runtime.failures.single())
                when (completion) {
                    is MutationCompletion.ReturnDenied -> {
                        val suppressed = assertIs<EntMutationPrivacyDeniedException>(failure.suppressed.single())
                        assertEquals(expectedState, suppressed.writeState)
                    }
                    is MutationCompletion.ReturnFailed -> assertSame(disclosure, failure.suppressed.single())
                    is MutationCompletion.Ready -> assertTrue(failure.suppressed.isEmpty())
                }
            }
        }
    }

    @Test
    fun `owned transaction rebases a pending database conflict without losing its classification or diagnostics`() {
        for (state in TransactionFailureState.entries) {
            val root = Harness(atomic = true)
            val tx = Harness(inTransaction = true)
            val cause = databaseConflict()
            val secondary = IllegalStateException("cleanup failed")
            tx.runFailure = cause
            root.ownedTransaction = { input, capture ->
                val pending = assertIs<EntMutationDatabaseConflictException>(failed(tx.executeOwned(input, capture)))
                assertEquals(MutationWriteState.TransactionPending, pending.writeState)
                pending.addSuppressed(secondary)
                transactionFailure(pending, state)
            }

            val failure = assertIs<EntMutationDatabaseConflictException>(failed(root.execute()))

            assertEquals(
                if (state == TransactionFailureState.NotCommitted) MutationWriteState.NotPersisted
                else MutationWriteState.PersistenceUnknown,
                failure.writeState,
            )
            assertEquals("40001", failure.code)
            assertSame(cause, failure.cause)
            assertSame(secondary, failure.suppressed.single())
        }
    }

    @Test
    fun `owned returned database conflicts are classified after commit or confirmed rollback`() {
        for (committed in listOf(false, true)) {
            val root = Harness(atomic = true)
            val tx = Harness(inTransaction = true)
            val cause = databaseConflict()
            val commitFailure = IllegalStateException("commit failed")
            tx.completion = MutationCompletion.ReturnFailed(cause)
            root.ownedTransaction = { input, capture ->
                val result = assertIs<MutationResult.Success<MutationCompletion<String>>>(tx.executeOwned(input, capture))
                assertTrue(tx.runtime.failures.isEmpty(), "returned LOAD failures remain neutral until completion")
                if (committed) TransactionResult.Success(result.value) else transactionFailure(commitFailure)
            }

            val failure = assertIs<EntMutationDatabaseConflictException>(failed(root.execute()))

            assertEquals(
                if (committed) MutationWriteState.Committed else MutationWriteState.NotPersisted,
                failure.writeState,
            )
            assertSame(cause, failure.cause)
            if (committed) {
                assertTrue(failure.suppressed.isEmpty())
            } else {
                assertSame(commitFailure, failure.suppressed.single())
            }
        }
    }

    @Test
    fun `confirmed rollback replaces a pending failure and preserves its suppressed errors`() {
        val cause = IllegalStateException("write failed")
        val secondary = IllegalStateException("secondary")
        val pending = EntUnexpectedMutationException(MutationWriteState.TransactionPending, cause)
        pending.addSuppressed(secondary)
        val harness = Harness(atomic = true)
        harness.ownedTransaction = { _, _ -> transactionFailure(pending) }

        val failure = unexpected(harness.execute())

        assertEquals(MutationWriteState.NotPersisted, failure.writeState)
        assertSame(cause, failure.cause)
        assertSame(secondary, failure.suppressed.single())
    }

    @Test
    fun `confirmed rollback retains a captured return failure as primary`() {
        val cause = IllegalStateException("LOAD aborted SQL transaction")
        for (completion in listOf(denied(), MutationCompletion.ReturnFailed(cause))) {
            val root = Harness(atomic = true)
            val tx = Harness(inTransaction = true)
            val commitFailure = IllegalStateException("commit failed")
            tx.completion = completion
            root.ownedTransaction = { input, capture ->
                assertIs<MutationResult.Success<*>>(tx.executeOwned(input, capture))
                transactionFailure(commitFailure)
            }

            val failure = failed(root.execute())

            assertEquals(MutationWriteState.NotPersisted, failure.writeState)
            assertSame(commitFailure, failure.suppressed.single())
            if (completion is MutationCompletion.ReturnDenied) {
                assertIs<EntMutationPrivacyDeniedException>(failure)
            } else {
                assertSame(cause, failure.cause)
            }
        }
    }

    @Test
    fun `unknown transaction outcome remains primary over a captured return failure`() {
        val cause = IllegalStateException("LOAD failed")
        for (completion in listOf(denied(), MutationCompletion.ReturnFailed(cause))) {
            val root = Harness(atomic = true)
            val tx = Harness(inTransaction = true)
            val commitFailure = IllegalStateException("commit outcome unknown")
            tx.completion = completion
            root.ownedTransaction = { input, capture ->
                assertIs<MutationResult.Success<*>>(tx.executeOwned(input, capture))
                transactionFailure(commitFailure, TransactionFailureState.OutcomeUnknown)
            }

            val failure = unexpected(root.execute())

            assertEquals(MutationWriteState.PersistenceUnknown, failure.writeState)
            assertSame(commitFailure, failure.cause)
            if (completion is MutationCompletion.ReturnDenied) {
                val suppressed = assertIs<EntMutationPrivacyDeniedException>(failure.suppressed.single())
                assertEquals(MutationWriteState.PersistenceUnknown, suppressed.writeState)
            } else {
                assertSame(cause, failure.suppressed.single())
            }
        }
    }

    @Test
    fun `a recorded mutation failure takes precedence over captured return denial`() {
        val root = Harness(atomic = true)
        val tx = Harness(inTransaction = true)
        val rejection = conflict()
        tx.completion = denied()
        root.ownedTransaction = { input, capture ->
            tx.executeOwned(input, capture)
            transactionFailure(rejection)
        }

        assertSame(rejection, failed(root.execute()))
        assertIs<EntMutationPrivacyDeniedException>(rejection.suppressed.single())
    }

    @Test
    fun `ordinary owned transaction wiring failure is captured as NotPersisted`() {
        val harness = Harness(atomic = true)
        val cause = IllegalStateException("transaction setup failed")
        harness.ownedTransaction = { _, _ -> throw cause }

        val failure = unexpected(harness.execute())

        assertEquals(MutationWriteState.NotPersisted, failure.writeState)
        assertSame(cause, failure.cause)
    }

    @Test
    fun `discarding the result does not rerun an operation or open another transaction`() {
        for (atomic in listOf(false, true)) {
            val harness = Harness(atomic = atomic)
            val tx = Harness(inTransaction = true)
            harness.bindTransaction(tx)

            val result = harness.execute()

            assertEquals(MutationResult.Success(Unit), result.withoutValue())
            assertEquals(MutationResult.Success("Ada"), result)
            assertEquals(1, harness.calls.size + tx.calls.size)
            assertEquals(1, harness.events.count { it == "preflight" })
            assertEquals(if (atomic) 1 else 0, tx.calls.size)
        }
    }

    @Test
    fun `discarding owned execution results preserves return failures after commit`() {
        for (completion in listOf(denied(), MutationCompletion.ReturnFailed(IllegalStateException("LOAD")))) {
            val root = Harness(atomic = true)
            val tx = Harness(inTransaction = true)
            tx.completion = completion
            root.bindTransaction(tx)

            val result = root.execute()

            assertSame<MutationResult<*>>(result, result.withoutValue())
            assertEquals(MutationWriteState.Committed, failed(result).writeState)
            assertSame(failed(result), root.runtime.failures.single())
            assertTrue(tx.runtime.failures.isEmpty())
        }
    }

    @Test
    fun `cancellation escapes without recording a mutation failure`() {
        for (atomic in listOf(false, true)) {
            val harness = Harness(atomic = atomic)
            val cancellation = CancellationException("cancelled")
            if (atomic) {
                harness.ownedTransaction = { _, _ -> throw cancellation }
            } else {
                harness.runFailure = cancellation
            }

            assertSame(cancellation, assertFailsWith<CancellationException> { harness.execute() })
            assertTrue(harness.runtime.failures.isEmpty())
        }
    }

    private data class Input(val value: String)

    private data class RequirementCase(
        val requirement: TransactionRequirement,
        val isMultiWrite: Boolean,
        val isRejected: Boolean,
    )

    private class Harness(
        inTransaction: Boolean = false,
        atomic: Boolean = false,
        multiWrite: Boolean = false,
        transactionRequirement: TransactionRequirement = TransactionRequirement.Optional,
    ) {
        val events = mutableListOf<String>()
        val driver = object : DatabaseDriver by NoopDriver {
            override val inTransaction: Boolean = inTransaction
        }
        val runtime = RecordingRuntime(events)
        val executor = MutationExecutor(driver, transactionRequirement, runtime)
        val ruleClient = TestRuleClient()
        val ruleClients = mutableListOf<TestRuleClient>()
        val calls = mutableListOf<Pair<MutationExecution, Input>>()
        var completion: MutationCompletion<String>? = null
        var writes = true
        var runFailure: Exception? = null
        var rejection: EntMutationException? = null
        var ownedTransaction: ((Input, MutationCompletionCapture) -> TransactionResult<MutationCompletion<String>>)? = null

        val operation = object : MutationOperation<TestRuleClient, Input, String> {
            override fun requirements(input: Input): MutationRequirements {
                events += "requirements"
                return MutationRequirements("Widget mutation", multiWrite, atomic)
            }

            override fun run(execution: MutationExecution, ruleClient: TestRuleClient, input: Input): MutationCompletion<String> {
                events += "run"
                ruleClients += ruleClient
                calls += execution to input
                rejection?.let { execution.reject(it) }
                if (writes) execution.markWriteSucceeded()
                runFailure?.let { throw it }
                return completion ?: MutationCompletion.Ready(input.value)
            }
        }

        fun execute(input: Input = Input("Ada")) = executor.execute(operation, input, ruleClient, ownedTransaction)

        fun executeOwned(input: Input, capture: MutationCompletionCapture) =
            executor.executeInOwnedTransactionForInternalUse(operation, input, ruleClient, capture)

        fun bindTransaction(tx: Harness) {
            ownedTransaction = { input, capture -> tx.executeOwned(input, capture).asTransactionResult() }
        }
    }

    private class RecordingRuntime(private val events: MutableList<String>) : MutationRuntime {
        val failures = mutableListOf<EntMutationException>()
        var preflightFailure: Exception? = null

        override fun checkMutationExecution() {
            events += "preflight"
            preflightFailure?.let { throw it }
        }

        override fun recordTransactionMutationFailure(exception: EntMutationException) {
            failures += exception
        }
    }

    private fun failed(result: MutationResult<*>): EntMutationException = assertIs<MutationResult.Failed>(result).exception

    private fun unexpected(result: MutationResult<*>): EntUnexpectedMutationException = assertIs(failed(result))

    private fun conflict() = EntConflictException("Widget", EntOperation.CREATE, "conflict", "conflict")

    private fun databaseConflict() = EntDatabaseConflictException("40001", "serialization failure", Exception("database"))

    private fun denied() = MutationCompletion.ReturnDenied(PrivacyDenial("Widget", EntityKey("id", 1L), "hidden"))

    companion object {
        private fun transactionFailure(
            exception: Exception,
            state: TransactionFailureState = TransactionFailureState.NotCommitted,
        ) = TransactionResult.failedForInternalUse(exception, state)

        private fun <Result> MutationResult<Result>.asTransactionResult(): TransactionResult<Result> = when (this) {
            is MutationResult.Success -> TransactionResult.Success(value)
            is MutationResult.Failed -> transactionFailure(exception)
        }
    }
}
