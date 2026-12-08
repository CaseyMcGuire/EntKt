@file:OptIn(org.jetbrains.kotlin.compiler.plugin.ExperimentalCompilerApi::class)

package entkt.codegen

import com.tschuchort.compiletesting.JvmCompilationResult
import com.tschuchort.compiletesting.KotlinCompilation
import com.tschuchort.compiletesting.SourceFile
import entkt.codegen.fixtures.Car
import entkt.codegen.fixtures.User
import entkt.schema.EntId
import entkt.schema.EntSchema
import kotlin.test.Test
import kotlin.test.assertEquals

/** Compile-time coverage for mixed scalar and batch lifecycle registration. */
class BatchLifecycleCodegenCompileTest {

    private class ActionHook : EntSchema("action_hooks", clientName = "actionHooks") {
        override val id = EntId.long()
    }

    private class BatchActionHook : EntSchema("batch_action_hooks", clientName = "batchActionHooks") {
        override val id = EntId.long()
    }

    private class TransformingHook : EntSchema("transforming_hooks", clientName = "transformingHooks") {
        override val id = EntId.long()
    }

    private class BatchTransformingHook : EntSchema("batch_transforming_hooks", clientName = "batchTransformingHooks") {
        override val id = EntId.long()
    }

    private class Widget : EntSchema("widgets", clientName = "widgets") {
        override val id = EntId.int()
    }

    private fun generatedSources(): List<SourceFile> {
        val car = Car()
        val user = User()
        val registry = mapOf<kotlin.reflect.KClass<out EntSchema>, EntSchema>(
            car::class to car,
            user::class to user,
        )
        car.finalize(registry)
        user.finalize(registry)
        return EntGenerator("com.example.ent", TEST_VIEWER_TYPE)
            .generate(listOf(SchemaInput(car), SchemaInput(user)))
            .toCompileTestSources()
    }

    private fun compile(snippet: SourceFile): JvmCompilationResult =
        compileSources(generatedSources() + snippet)

    @Test
    fun `generated lifecycle DSL accepts scalar spread and explicit batch callbacks together`() {
        val result = compile(
            SourceFile.kotlin(
                "BatchLifecycleRegistrationSnippet.kt",
                """
                package com.example.app

                import com.example.ent.Car
                import com.example.ent.CarBeforeCreateState
                import com.example.ent.CarWriteCandidate
                import com.example.ent.CarPolicyScope
                import com.example.ent.EntClient
                import com.example.ent.ReadOnlyEntClient
                import entkt.runtime.driver.DatabaseDriver
                import entkt.runtime.hook.ActionHook
                import entkt.runtime.hook.BatchActionHook
                import entkt.runtime.hook.BatchTransformingHook
                import entkt.runtime.hook.TransformingHook
                import entkt.runtime.hook.batchActionHook
                import entkt.runtime.hook.batchTransformingHook
                import com.example.auth.AppViewer
                import entkt.runtime.privacy.BatchPrivacyRule
                import entkt.runtime.privacy.EntityPolicy
                import entkt.runtime.privacy.PrivacyDecision
                import entkt.runtime.privacy.PrivacyRule
                import entkt.runtime.privacy.allowAll
                import entkt.runtime.privacy.batchPrivacyRule
                import entkt.runtime.validation.BatchValidationRule
                import entkt.runtime.validation.ValidationDecision
                import entkt.runtime.validation.ValidationRule
                import entkt.runtime.validation.batchValidationRule

                private val scalarLoad = PrivacyRule<AppViewer, ReadOnlyEntClient, Car> { _, _ ->
                    PrivacyDecision.Continue
                }
                private val scalarLoads = arrayOf(scalarLoad)
                private val batchLoad: BatchPrivacyRule<AppViewer, ReadOnlyEntClient, Car> =
                    batchPrivacyRule<AppViewer, ReadOnlyEntClient, Car> { _, batch ->
                        batch.decideEach { PrivacyDecision.Allow }
                    }

                private val scalarCreate = ValidationRule<ReadOnlyEntClient, CarWriteCandidate> { _, _ ->
                    ValidationDecision.Valid
                }
                private val actionHook: BatchActionHook<Car> = ActionHook<Car> { }
                private val transformingHook: BatchTransformingHook<CarBeforeCreateState> =
                    TransformingHook<CarBeforeCreateState> { it }
                private val scalarCreates = arrayOf(scalarCreate)
                private val batchCreate: BatchValidationRule<ReadOnlyEntClient, CarWriteCandidate> =
                    batchValidationRule<ReadOnlyEntClient, CarWriteCandidate> { _, batch ->
                        batch.decideEach { ValidationDecision.Valid }
                    }

                private object MixedPolicy : EntityPolicy<Car, CarPolicyScope> {
                    override fun configure(scope: CarPolicyScope) = scope.run {
                        privacy {
                            load(allowAll)
                            load(PrivacyRule { _, _ -> PrivacyDecision.Continue })
                            load(*scalarLoads)
                            load(batchPrivacyRule { _, batch ->
                                batch.decideEach { PrivacyDecision.Allow }
                            })
                            load(batchLoad)
                            load(scalarLoad)
                        }
                        validation {
                            create(ValidationRule { _, _ -> ValidationDecision.Valid })
                            create(*scalarCreates)
                            create(batchValidationRule { _, batch ->
                                batch.decideEach { ValidationDecision.Valid }
                            })
                            create(batchCreate)
                            create(scalarCreate)
                        }
                    }
                }

                fun configuredClient(driver: DatabaseDriver): EntClient = EntClient(driver) {
                    policies { cars(MixedPolicy) }
                    hooks {
                        cars {
                            beforeCreate { state -> state }
                            beforeCreate(TransformingHook<CarBeforeCreateState> { it })
                            beforeCreate(transformingHook)
                            beforeCreate(batchTransformingHook<CarBeforeCreateState> { it })
                            beforeCreate { state -> state }
                            afterCreate(actionHook)
                            afterCreate(batchActionHook<Car> { })
                        }
                    }
                }
                """.trimIndent(),
            ),
        )

        assertEquals(
            KotlinCompilation.ExitCode.OK,
            result.exitCode,
            "Expected mixed scalar and batch lifecycle registrations to compile, got:\n${result.messages}",
        )
    }

    @Test
    fun `batch privacy helpers retain inferred lifecycle types and the stock allowAll rule`() {
        val result = compile(
            SourceFile.kotlin(
                "BatchPrivacyHelpersSnippet.kt",
                """
                package com.example.app

                import com.example.ent.Car
                import com.example.ent.CarPolicyScope
                import com.example.ent.ReadOnlyEntClient
                import entkt.runtime.privacy.BatchPrivacyRule
                import entkt.runtime.privacy.EntityPolicy
                import com.example.auth.AppViewer
                import entkt.runtime.privacy.allowAll
                import entkt.runtime.privacy.batchPrivacyRule
                import entkt.runtime.privacy.denyAll

                private val authenticated: BatchPrivacyRule<AppViewer, ReadOnlyEntClient, Car> =
                    batchPrivacyRule { context, batch ->
                        if (context.viewer.userId == null) {
                            batch.denyAll("authentication required")
                        } else {
                            batch.allowAll()
                        }
                    }

                object BatchPrivacyHelpersPolicy : EntityPolicy<Car, CarPolicyScope> {
                    override fun configure(scope: CarPolicyScope) = scope.privacy {
                        load(authenticated)
                        load(allowAll)
                        create(batchPrivacyRule { _, batch -> batch.allowAll() })
                        update(batchPrivacyRule { _, batch -> batch.denyAll("updates disabled") })
                        delete(batchPrivacyRule { _, batch -> batch.denyAll("deletes disabled") })
                    }
                }
                """.trimIndent(),
            ),
        )

        assertEquals(KotlinCompilation.ExitCode.OK, result.exitCode, result.messages)
    }

    @Test
    fun `entity names do not collide with action or transforming hook contracts`() {
        val schemas = listOf(
            ActionHook(),
            BatchActionHook(),
            TransformingHook(),
            BatchTransformingHook(),
        )
        val registry = schemas.associateBy { it::class }
        schemas.forEach { it.finalize(registry) }
        val generated = EntGenerator("com.example.ent", TEST_VIEWER_TYPE)
            .generate(schemas.map { SchemaInput(it) })
            .toCompileTestSources()

        val result = compileSources(generated)

        assertEquals(
            KotlinCompilation.ExitCode.OK,
            result.exitCode,
            "Expected runtime hook contract imports to avoid entity-name collisions, got:\n${result.messages}",
        )
    }

    @Test
    fun `action and transforming hooks cannot be registered in each other's phases`() {
        val result = compile(
            SourceFile.kotlin(
                "MismatchedHookKinds.kt",
                """
                package com.example.app

                import com.example.ent.Car
                import com.example.ent.CarBeforeCreateState
                import com.example.ent.EntClient
                import entkt.runtime.driver.DatabaseDriver
                import entkt.runtime.hook.ActionHook
                import entkt.runtime.hook.TransformingHook

                fun configuredClient(driver: DatabaseDriver): EntClient = EntClient(driver) {
                    hooks {
                        cars {
                            beforeCreate(ActionHook<CarBeforeCreateState> { })
                            afterCreate(TransformingHook<Car> { it })
                        }
                    }
                }
                """.trimIndent(),
            ),
        )

        assertEquals(
            KotlinCompilation.ExitCode.COMPILATION_ERROR,
            result.exitCode,
            "Expected mismatched hook kinds to fail compilation, got:\n${result.messages}",
        )
    }

    @Test
    fun `entity named List does not shadow generated collection constructors`() {
        val widget = Widget()
        widget.finalize(mapOf(widget::class to widget))
        val generated = EntGenerator("com.example.ent", TEST_VIEWER_TYPE)
            .generate(listOf(SchemaInput(widget)))
            .toCompileTestSources() + SourceFile.kotlin(
            "List.kt",
            """
            package com.example.ent

            class List
            """.trimIndent(),
            )

        val result = compileSources(generated)

        assertEquals(
            KotlinCompilation.ExitCode.OK,
            result.exitCode,
            "Expected collection constructors to avoid an entity named List, got:\n${result.messages}",
        )
    }

    @Test
    fun `generated all batches LOAD privacy in row order and captures malformed cardinality`() {
        val widget = Widget()
        val generated = EntGenerator("com.example.ent", TEST_VIEWER_TYPE)
            .generate(listOf(SchemaInput(widget)))
            .toCompileTestSources()
        val probe = SourceFile.kotlin(
            "BatchLifecycleRuntimeProbe.kt",
            """
            package com.example.app

            import com.example.ent.EntClient
            import com.example.ent.ReadOnlyEntClient
            import com.example.ent.Widget
            import com.example.ent.WidgetPolicyScope
            import entkt.query.OrderField
            import entkt.query.Predicate
            import entkt.runtime.driver.DatabaseDriver
            import entkt.runtime.driver.NoopDriver
            import entkt.runtime.privacy.EntityPolicy
            import entkt.runtime.privacy.PrivacyDecision
            import entkt.runtime.privacy.PrivacyRule
            import entkt.runtime.privacy.ViewerContext
            import entkt.runtime.privacy.PrivacyRuleContext
            import com.example.auth.AppViewer
            import entkt.runtime.privacy.batchPrivacyRule
            import entkt.runtime.rule.RuleBatch
            import entkt.runtime.rule.RuleDecisions
            import entkt.runtime.result.EntBatchRuleContractException
            import entkt.runtime.result.EntPrivacyDeniedException
            import entkt.runtime.result.LoadDenialOrigin
            import entkt.runtime.result.ReadCollectionResult
            import entkt.runtime.result.ReadResult

            object BatchLifecycleRuntimeProbe {
                private fun rowDriver(vararg ids: Int): DatabaseDriver = object : DatabaseDriver by NoopDriver {
                    override fun query(
                        table: String,
                        predicates: List<Predicate<*>>,
                        orderBy: List<OrderField<*>>,
                        limit: Int?,
                        offset: Int?,
                        lockMode: entkt.runtime.query.QueryLockMode,
                    ): List<Map<String, Any?>> = ids.map { mapOf("id" to it) }
                }

                private fun loadPolicy(
                    block: (
                        PrivacyRuleContext<AppViewer, ReadOnlyEntClient>,
                        RuleBatch<Widget>,
                    ) -> RuleDecisions<PrivacyDecision>,
                ): EntityPolicy<Widget, WidgetPolicyScope> =
                    object : EntityPolicy<Widget, WidgetPolicyScope> {
                        override fun configure(scope: WidgetPolicyScope) = scope.run {
                            privacy { load(batchPrivacyRule(block)) }
                        }
                    }

                @JvmStatic
                fun run(): String {
                    val viewerContext = ViewerContext.AsViewer(AppViewer(userId = java.util.UUID(0L, 1L)))
                    val batchIds = mutableListOf<List<Int>>()
                    val batchPolicy = object : EntityPolicy<Widget, WidgetPolicyScope> {
                        override fun configure(scope: WidgetPolicyScope) = scope.run {
                            privacy {
                                load(batchPrivacyRule<AppViewer, ReadOnlyEntClient, Widget> { _, batch ->
                                    batchIds += batch.map { it.id }
                                    batch.decideEach { PrivacyDecision.Allow }
                                })
                            }
                        }
                    }
                    val batchOrder = (100 downTo 1).toList()
                    val loadedIds = EntClient(rowDriver(*batchOrder.toIntArray())) {
                        policies { widgets(batchPolicy) }
                    }.widgets.query().all(viewerContext).getOrThrow().map { it.id }
                    check(loadedIds == batchOrder)
                    check(batchIds == listOf(batchOrder))

                    val mixedResult = EntClient(rowDriver(30, 10, 40, 20)) {
                        policies {
                            widgets(loadPolicy { _, batch ->
                                batch.decideEach { item ->
                                    when (item.id) {
                                        10 -> PrivacyDecision.Deny("deny-10")
                                        20 -> PrivacyDecision.Deny("deny-20")
                                        else -> PrivacyDecision.Allow
                                    }
                                }
                            })
                        }
                    }.widgets.query().all(viewerContext)
                    val mixedEntries = (mixedResult as? ReadCollectionResult.Completed)?.entries
                        ?: error("expected mixed ReadCollectionResult.Completed, got ${'$'}mixedResult")
                    check(mixedEntries.map { (it as? ReadResult.Success)?.value?.id } == listOf(30, null, 40, null))
                    val mixedDenials = mixedEntries.filterIsInstance<ReadResult.Failed>().map { entry ->
                        val exception = entry.exception as? EntPrivacyDeniedException
                            ?: error("expected EntPrivacyDeniedException, got ${'$'}{entry.exception}")
                        check(exception.origin == LoadDenialOrigin.Root)
                        exception.denials.single()
                    }
                    check(mixedDenials.map { it.entityType } == listOf("Widget", "Widget"))
                    check(
                        mixedDenials.map { Triple(it.entityKey.field, it.entityKey.value, it.reason) } ==
                            listOf(
                                Triple<String, Any, String>("id", 10, "deny-10"),
                                Triple<String, Any, String>("id", 20, "deny-20"),
                            )
                    )

                    val scalarIds = mutableListOf<Int>()
                    val scalarPolicy = object : EntityPolicy<Widget, WidgetPolicyScope> {
                        override fun configure(scope: WidgetPolicyScope) = scope.run {
                            privacy {
                                load(PrivacyRule { _, item ->
                                    scalarIds += item.id
                                    PrivacyDecision.Allow
                                })
                            }
                        }
                    }
                    EntClient(rowDriver(8, 5, 6)) {
                        policies { widgets(scalarPolicy) }
                    }.widgets.query().all(viewerContext).getOrThrow()
                    check(scalarIds == listOf(8, 5, 6))

                    var emptyBatchCalls = 0
                    val emptyPolicy = object : EntityPolicy<Widget, WidgetPolicyScope> {
                        override fun configure(scope: WidgetPolicyScope) = scope.run {
                            privacy {
                                load(batchPrivacyRule<AppViewer, ReadOnlyEntClient, Widget> { _, batch ->
                                    emptyBatchCalls += 1
                                    batch.decideEach { PrivacyDecision.Allow }
                                })
                            }
                        }
                    }
                    val empty = EntClient(rowDriver()) {
                        policies { widgets(emptyPolicy) }
                    }.widgets.query().all(viewerContext).getOrThrow()
                    check(empty.isEmpty())
                    check(emptyBatchCalls == 0)

                    var bypassBatchCalls = 0
                    val bypassRoot = EntClient(rowDriver(71, 72)) {
                        policies {
                            widgets(loadPolicy { _, _ ->
                                bypassBatchCalls += 1
                                error("PrivacyBypass must not invoke LOAD rules")
                            })
                        }
                    }
                    val bypassContext = ViewerContext.privacyBypass_DANGEROUS("generated-probe")
                    val bypassIds = bypassRoot.widgets.query().all(bypassContext).getOrThrow().map { it.id }
                    check(bypassIds == listOf(71, 72))
                    check(bypassBatchCalls == 0)

                    val singletonBatches = mutableListOf<List<Int>>()
                    val singletonPolicy = loadPolicy { _, batch ->
                        singletonBatches += batch.map { it.id }
                        batch.decideEach { PrivacyDecision.Allow }
                    }
                    val found = EntClient(rowDriver(41)) {
                        policies { widgets(singletonPolicy) }
                    }.widgets.findById(viewerContext, 41).getOrThrow()
                    check(found?.id == 41)
                    val first = EntClient(rowDriver(42)) {
                        policies { widgets(singletonPolicy) }
                    }.widgets.query().firstOrNull(viewerContext).getOrThrow()
                    check(first?.id == 42)
                    check(singletonBatches == listOf(listOf(41), listOf(42)))

                    val presentCallbackCount = singletonBatches.size
                    val missing = EntClient(rowDriver()) {
                        policies { widgets(singletonPolicy) }
                    }.widgets.findById(viewerContext, 404).getOrThrow()
                    check(missing == null)
                    val noFirst = EntClient(rowDriver()) {
                        policies { widgets(singletonPolicy) }
                    }.widgets.query().firstOrNull(viewerContext).getOrThrow()
                    check(noFirst == null)
                    check(singletonBatches.size == presentCallbackCount)

                    var priorDecisions: RuleDecisions<PrivacyDecision>? = null
                    val foreignDecisionsPolicy = object : EntityPolicy<Widget, WidgetPolicyScope> {
                        override fun configure(scope: WidgetPolicyScope) = scope.run {
                            privacy {
                                load(batchPrivacyRule<AppViewer, ReadOnlyEntClient, Widget> { _, batch ->
                                    priorDecisions ?: batch.decideEach { PrivacyDecision.Allow }
                                        .also { priorDecisions = it }
                                })
                            }
                        }
                    }
                    val foreignClient = EntClient(rowDriver(4, 7, 9)) {
                        policies { widgets(foreignDecisionsPolicy) }
                    }
                    foreignClient.widgets.query().all(viewerContext).getOrThrow()
                    val foreign = foreignClient.widgets.query().all(viewerContext)
                    val failure = foreign as? ReadCollectionResult.Failed
                        ?: error("expected ReadCollectionResult.Failed, got ${'$'}foreign")
                    val contract = failure.exception as? EntBatchRuleContractException
                        ?: error("expected EntBatchRuleContractException, got ${'$'}{failure.exception}")
                    check(contract.foreignBatchResult)

                    return "${'$'}{batchIds.size}:${'$'}{batchIds.single().size}:" +
                        "${'$'}{batchIds.single().first()}:${'$'}{batchIds.single().last()}|" +
                        "${'$'}{scalarIds.joinToString(",")}|${'$'}emptyBatchCalls|" +
                        "${'$'}{contract.expectedSize}:${'$'}{contract.actualSize}:${'$'}{contract.foreignBatchResult}|" +
                        "${'$'}{mixedDenials.size}:${'$'}{mixedDenials.first().entityKey.value}:" +
                        "${'$'}{mixedDenials.last().entityKey.value}|${'$'}bypassBatchCalls:" +
                        "${'$'}{bypassIds.size}|${'$'}{singletonBatches.joinToString(";") { it.single().toString() }}"
                }
            }
            """.trimIndent(),
        )

        val result = compileSources(generated + probe)
        assertEquals(
            KotlinCompilation.ExitCode.OK,
            result.exitCode,
            "Expected generated plural LOAD batch-runtime probe to compile, got:\n${result.messages}",
        )

        val probeClass = result.classLoader.loadClass("com.example.app.BatchLifecycleRuntimeProbe")
        assertEquals(
            "1:100:100:1|8,5,6|0|3:3:true|2:10:20|0:2|41;42",
            probeClass.getMethod("run").invoke(null),
        )
    }
}
