@file:OptIn(entkt.query.EntktInternal::class)

package entkt.runtime.privacy

import entkt.runtime.result.EntBatchRuleContractException
import entkt.runtime.rule.RuleBatch
import entkt.runtime.rule.TestRuleClient
import java.util.concurrent.CancellationException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFails
import kotlin.test.assertFailsWith
import kotlin.test.assertSame
import kotlin.test.assertTrue

class PrivacyEvaluatorTest {
    private data class Record(val id: Long)

    private val viewerContext = ViewerContext.AsViewer(TestViewer.User(7L))
    private val ruleClient = TestRuleClient()

    private fun evaluator(
        operation: PrivacyOperation,
        vararg rules: BatchPrivacyRule<TestViewer, TestRuleClient, Record>,
    ): PrivacyEvaluator<TestViewer, TestRuleClient, Record> =
        PrivacyEvaluator("StoredRecord", operation, rules.asList())

    /** One `input to denial reason` pair per outcome, in outcome order, with a `null` reason for an allowed input. */
    private fun PrivacyEvaluation<Record>.inputsToDenialReasons(): List<Pair<Record, String?>> =
        map { outcome ->
            when (outcome) {
                is PrivacyOutcome.Allowed -> outcome.subject to null
                is PrivacyOutcome.Denied -> outcome.subject to outcome.reason
            }
        }

    @Test
    fun `rules run in registration order and each rule receives only the inputs earlier rules left undecided`() {
        val contexts = mutableListOf<PrivacyRuleContext<TestViewer, TestRuleClient>>()
        val batches = mutableListOf<List<Record>>()
        // Rule N allows the input with ID 10 * N + 1, denies the one with ID 10 * N + 2 and leaves the rest undecided.
        fun decidingRule(ruleNumber: Long) = batchPrivacyRule<TestViewer, TestRuleClient, Record> { context, batch ->
            contexts += context
            batches += batch.toList()
            batch.decideEach { record ->
                when (record.id) {
                    10 * ruleNumber + 1 -> PrivacyDecision.Allow
                    10 * ruleNumber + 2 -> PrivacyDecision.Deny("denied by rule $ruleNumber")
                    else -> PrivacyDecision.Continue
                }
            }
        }
        val inputs = listOf(Record(99), Record(22), Record(11), Record(21), Record(12))

        val evaluation = evaluator(PrivacyOperation.UPDATE, decidingRule(1), decidingRule(2), decidingRule(3))
            .evaluate(viewerContext, ruleClient, inputs)

        assertEquals(
            listOf(
                inputs,
                listOf(Record(99), Record(22), Record(21)),
                listOf(Record(99)),
            ),
            batches,
        )
        assertSame(inputs[0], batches[2].single())
        assertEquals(
            listOf(
                inputs[0] to "no update rule allowed access",
                inputs[1] to "denied by rule 2",
                inputs[2] to null,
                inputs[3] to null,
                inputs[4] to "denied by rule 1",
            ),
            evaluation.inputsToDenialReasons(),
        )
        evaluation.forEachIndexed { index, outcome -> assertSame(inputs[index], outcome.subject) }
        assertEquals(3, contexts.size)
        contexts.forEach { context ->
            assertSame(contexts.first(), context)
            assertSame(viewerContext, context.callerViewerContext)
            assertSame(ruleClient, context.client)
        }
    }

    @Test
    fun `a rule that decides every input stops the later rules`() {
        val evaluation = evaluator(
            PrivacyOperation.DELETE,
            PrivacyRule { _, record ->
                if (record.id == 1L) PrivacyDecision.Allow else PrivacyDecision.Deny("not the owner")
            },
            batchPrivacyRule { _, _ -> error("a later rule must not run once every input is decided") },
        ).evaluate(viewerContext, ruleClient, listOf(Record(1), Record(2)))

        assertEquals(listOf(Record(1)), evaluation.allowedSubjects())
        assertEquals("not the owner", evaluation.deniedOutcomes().single().reason)
    }

    @Test
    fun `duplicate inputs keep independent decisions by position`() {
        val record = Record(1)
        val laterBatches = mutableListOf<List<Record>>()

        val evaluation = evaluator(
            PrivacyOperation.CREATE,
            batchPrivacyRule { _, batch ->
                batch.decideEachIndexed { index, _ ->
                    if (index == 0) PrivacyDecision.Deny("first occurrence") else PrivacyDecision.Continue
                }
            },
            batchPrivacyRule { _, batch ->
                laterBatches += batch.toList()
                batch.allowAll()
            },
        ).evaluate(viewerContext, ruleClient, listOf(record, record))

        assertSame(record, laterBatches.single().single())
        assertEquals(listOf(record to "first occurrence", record to null), evaluation.inputsToDenialReasons())
        evaluation.forEach { outcome -> assertSame(record, outcome.subject) }
    }

    @Test
    fun `an operation with no rules or only undecided rules denies every input with its own reason`() {
        val inputs = listOf(Record(1), Record(2))
        val undecided = PrivacyRule<TestViewer, TestRuleClient, Record> { _, _ -> PrivacyDecision.Continue }
        val operationToReason = mapOf(
            PrivacyOperation.LOAD to "no load rule allowed access",
            PrivacyOperation.CREATE to "no create rule allowed access",
            PrivacyOperation.UPDATE to "no update rule allowed access",
            PrivacyOperation.DELETE to "no delete rule allowed access",
        )

        for ((operation, reason) in operationToReason) {
            for (evaluator in listOf(evaluator(operation), evaluator(operation, undecided, undecided))) {
                val evaluation = evaluator.evaluate(viewerContext, ruleClient, inputs)

                assertEquals(inputs.map { input -> input to reason }, evaluation.inputsToDenialReasons())
            }
        }
    }

    @Test
    fun `empty inputs and a privacy bypass run no rule`() {
        val record = Record(1)
        val evaluator = evaluator(
            PrivacyOperation.LOAD,
            batchPrivacyRule { _, _ -> error("the rule must not run") },
        )

        val empty = evaluator.evaluate(viewerContext, ruleClient, emptyList())
        val bypassed = evaluator.evaluate(
            ViewerContext.privacyBypass_DANGEROUS("evaluator test"),
            ruleClient,
            listOf(record, Record(2), record),
        )

        assertTrue(empty.isEmpty())
        assertEquals(listOf(record, Record(2), record), bypassed.allowedSubjects())
        assertSame(record, bypassed.allowedSubjects()[0])
        assertSame(record, bypassed.allowedSubjects()[2])
    }

    @Test
    fun `rule exceptions escape unchanged including cancellation`() {
        for (failure in listOf(IllegalStateException("rule failed"), CancellationException("cancelled"))) {
            val evaluator = evaluator(
                PrivacyOperation.UPDATE,
                PrivacyRule { _, _ -> throw failure },
                batchPrivacyRule { _, _ -> error("a rule after the failure must not run") },
            )

            val thrown = assertFails { evaluator.evaluate(viewerContext, ruleClient, listOf(Record(1))) }

            assertSame(failure, thrown)
        }
    }

    @Test
    fun `decisions from another batch fail with the entity and operation of the evaluator`() {
        val record = Record(1)
        val foreignDecisions = RuleBatch.from(listOf(record)).decideEach { PrivacyDecision.Allow }

        for (operation in PrivacyOperation.entries) {
            val evaluator = evaluator(operation, batchPrivacyRule { _, _ -> foreignDecisions })

            val failure = assertFailsWith<EntBatchRuleContractException> {
                evaluator.evaluate(viewerContext, ruleClient, listOf(record))
            }

            assertEquals("StoredRecord ${operation.name} privacy", failure.lifecycle)
            assertTrue(failure.foreignBatchResult)
            assertEquals(
                "Batch rule contract violation for StoredRecord ${operation.name} privacy: " +
                    "decisions belong to a different rule batch",
                failure.message,
            )
        }
    }

    @Test
    fun `a nested evaluation does not disturb the context inputs or decisions of the outer one`() {
        val nestedViewerContext = ViewerContext.AsViewer(TestViewer.User(8L))
        val nestedClient = TestRuleClient()
        val nestedRecord = Record(2)
        val outerRecords = listOf(Record(1), Record(3))
        var outerContext: PrivacyRuleContext<TestViewer, TestRuleClient>? = null
        // The first rule re-enters the evaluator as another viewer while the outer evaluation is still undecided.
        lateinit var evaluator: PrivacyEvaluator<TestViewer, TestRuleClient, Record>
        evaluator = evaluator(
            PrivacyOperation.LOAD,
            batchPrivacyRule { context, batch ->
                if (context.callerViewerContext === viewerContext) {
                    outerContext = context
                    val nested = evaluator.evaluate(nestedViewerContext, nestedClient, listOf(nestedRecord, nestedRecord))
                    assertEquals(listOf(nestedRecord, nestedRecord), nested.allowedSubjects())
                    assertEquals(outerRecords, batch)
                    batch.decideEach { PrivacyDecision.Continue }
                } else {
                    assertSame(nestedViewerContext, context.callerViewerContext)
                    assertSame(nestedClient, context.client)
                    batch.allowAll()
                }
            },
            batchPrivacyRule { context, batch ->
                assertSame(outerContext, context)
                assertSame(ruleClient, context.client)
                assertEquals(outerRecords, batch)
                batch.decideEachIndexed { index, _ ->
                    if (index == 0) PrivacyDecision.Allow else PrivacyDecision.Deny("outer denial")
                }
            },
        )

        val outer = evaluator.evaluate(viewerContext, ruleClient, outerRecords)

        assertEquals(listOf(outerRecords[0] to null, outerRecords[1] to "outer denial"), outer.inputsToDenialReasons())
    }

    @Test
    fun `each evaluation uses the viewer context and client it was given`() {
        val contexts = mutableListOf<PrivacyRuleContext<TestViewer, TestRuleClient>>()
        val evaluator = evaluator(
            PrivacyOperation.CREATE,
            PrivacyRule { context, _ ->
                contexts += context
                PrivacyDecision.Allow
            },
        )
        val secondViewerContext = ViewerContext.AsViewer(TestViewer.User(8L))
        val secondClient = TestRuleClient()

        evaluator.evaluate(viewerContext, ruleClient, listOf(Record(1)))
        evaluator.evaluate(secondViewerContext, secondClient, listOf(Record(1)))

        assertEquals(2, contexts.size)
        assertSame(viewerContext, contexts[0].callerViewerContext)
        assertSame(ruleClient, contexts[0].client)
        assertSame(secondViewerContext, contexts[1].callerViewerContext)
        assertSame(secondClient, contexts[1].client)
    }
}
