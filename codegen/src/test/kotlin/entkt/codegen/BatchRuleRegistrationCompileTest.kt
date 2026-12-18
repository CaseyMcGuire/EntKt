@file:OptIn(org.jetbrains.kotlin.compiler.plugin.ExperimentalCompilerApi::class)

package entkt.codegen

import com.tschuchort.compiletesting.JvmCompilationResult
import com.tschuchort.compiletesting.KotlinCompilation
import com.tschuchort.compiletesting.SourceFile
import entkt.schema.EntId
import entkt.schema.EntSchema
import java.lang.reflect.InvocationTargetException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class BatchRuleRegistrationCompileTest {
    private class Widget : EntSchema("widgets", clientName = "widgets") {
        override val id = EntId.long()
        val name by string("name")
    }

    private fun compile(vararg application: SourceFile): JvmCompilationResult {
        val generated = EntGenerator("com.example.ent", TEST_VIEWER_TYPE)
            .generateFileSpecs(listOf(Widget()))
            .toCompileTestSources()
        return compileSources(generated + application)
    }

    private fun source(name: String, body: String): SourceFile = SourceFile.kotlin(
        "$name.kt",
        """
        package com.example.app

        import com.example.ent.*
        import com.example.auth.AppViewer
        import entkt.runtime.privacy.*
        import entkt.runtime.validation.*
        import kotlin.test.assertEquals

        $body
        """.trimIndent(),
    )

    @Test
    fun `privacy accepts single multiple and spread batch rules in every phase`() {
        val result = compile(source("PrivacyVarargs", """
            fun register(
                scope: WidgetPrivacyScope,
                load: BatchPrivacyRule<AppViewer, ReadOnlyEntClient, Widget>,
                create: BatchPrivacyRule<AppViewer, ReadOnlyEntClient, WidgetWriteCandidate>,
                update: BatchPrivacyRule<AppViewer, ReadOnlyEntClient, WidgetUpdateRuleInput>,
                delete: BatchPrivacyRule<AppViewer, ReadOnlyEntClient, WidgetDeleteRuleInput>,
            ) {
                scope.load()
                scope.load(load)
                scope.load(load, load)
                scope.load(*arrayOf(load, load))
                scope.load(*emptyArray<BatchPrivacyRule<AppViewer, ReadOnlyEntClient, Widget>>())
                scope.create()
                scope.create(create)
                scope.create(create, create)
                scope.create(*arrayOf(create, create))
                scope.create(*emptyArray<BatchPrivacyRule<AppViewer, ReadOnlyEntClient, WidgetWriteCandidate>>())
                scope.update()
                scope.update(update)
                scope.update(update, update)
                scope.update(*arrayOf(update, update))
                scope.update(*emptyArray<BatchPrivacyRule<AppViewer, ReadOnlyEntClient, WidgetUpdateRuleInput>>())
                scope.delete()
                scope.delete(delete)
                scope.delete(delete, delete)
                scope.delete(*arrayOf(delete, delete))
                scope.delete(*emptyArray<BatchPrivacyRule<AppViewer, ReadOnlyEntClient, WidgetDeleteRuleInput>>())

                scope.load(
                    batchPrivacyRule { _, batch ->
                        batch.decideEach { if (it.name.isBlank()) PrivacyDecision.Deny("blank") else PrivacyDecision.Allow }
                    },
                    batchPrivacyRule { _, batch -> batch.decideEach { PrivacyDecision.Continue } },
                )
            }
        """.trimIndent()))

        assertEquals(KotlinCompilation.ExitCode.OK, result.exitCode, result.messages)
    }

    @Test
    fun `validation accepts single multiple and spread batch rules in every phase`() {
        val result = compile(source("ValidationVarargs", """
            fun register(
                scope: WidgetValidationScope,
                create: BatchValidationRule<ReadOnlyEntClient, WidgetWriteCandidate>,
                update: BatchValidationRule<ReadOnlyEntClient, WidgetUpdateRuleInput>,
                delete: BatchValidationRule<ReadOnlyEntClient, WidgetDeleteRuleInput>,
            ) {
                scope.create()
                scope.create(create)
                scope.create(create, create)
                scope.create(*arrayOf(create, create))
                scope.create(*emptyArray<BatchValidationRule<ReadOnlyEntClient, WidgetWriteCandidate>>())
                scope.update()
                scope.update(update)
                scope.update(update, update)
                scope.update(*arrayOf(update, update))
                scope.update(*emptyArray<BatchValidationRule<ReadOnlyEntClient, WidgetUpdateRuleInput>>())
                scope.delete()
                scope.delete(delete)
                scope.delete(delete, delete)
                scope.delete(*arrayOf(delete, delete))
                scope.delete(*emptyArray<BatchValidationRule<ReadOnlyEntClient, WidgetDeleteRuleInput>>())

                scope.create(
                    batchValidationRule { _, batch ->
                        batch.decideEach { if (it.name.isBlank()) ValidationDecision.Invalid("blank") else ValidationDecision.Valid }
                    },
                    batchValidationRule { _, batch -> batch.decideEach { ValidationDecision.Valid } },
                )
            }
        """.trimIndent()))

        assertEquals(KotlinCompilation.ExitCode.OK, result.exitCode, result.messages)
    }

    @Test
    fun `scalar constructors infer clients and lifecycle items through batch registration`() {
        val result = compile(source("ScalarInference", """
            fun privacy(scope: WidgetPrivacyScope) {
                scope.load(PrivacyRule { context, item ->
                    val client: ReadOnlyEntClient = context.client
                    val entity: Widget = item
                    PrivacyDecision.Allow
                })
                scope.create(PrivacyRule { context, item ->
                    val client: ReadOnlyEntClient = context.client
                    val candidate: WidgetWriteCandidate = item
                    PrivacyDecision.Allow
                })
                scope.update(PrivacyRule { context, item ->
                    val client: ReadOnlyEntClient = context.client
                    val input: WidgetUpdateRuleInput = item
                    PrivacyDecision.Allow
                })
                scope.delete(PrivacyRule { context, item ->
                    val client: ReadOnlyEntClient = context.client
                    val input: WidgetDeleteRuleInput = item
                    PrivacyDecision.Allow
                })
            }

            fun validation(scope: WidgetValidationScope) {
                scope.create(ValidationRule { context, item ->
                    val client: ReadOnlyEntClient = context.client
                    val candidate: WidgetWriteCandidate = item
                    ValidationDecision.Valid
                })
                scope.update(ValidationRule { context, item ->
                    val client: ReadOnlyEntClient = context.client
                    val input: WidgetUpdateRuleInput = item
                    ValidationDecision.Valid
                })
                scope.delete(ValidationRule { context, item ->
                    val client: ReadOnlyEntClient = context.client
                    val input: WidgetDeleteRuleInput = item
                    ValidationDecision.Valid
                })
            }
        """.trimIndent()))

        assertEquals(KotlinCompilation.ExitCode.OK, result.exitCode, result.messages)
    }

    @Test
    fun `Java uses the same method names for scalar batch and mixed registrations`() {
        val result = compile(SourceFile.java(
            "BatchVarargsJava.java",
            """
            package com.example.app;

            import com.example.ent.*;
            import entkt.runtime.mutation.DeleteRuleInput;
            import com.example.auth.AppViewer;
            import entkt.runtime.privacy.*;
            import entkt.runtime.validation.*;

            public final class BatchVarargsJava {
                public static void privacy(
                    WidgetPrivacyScope scope,
                    BatchPrivacyRule<AppViewer, ReadOnlyEntClient, Widget>[] load,
                    BatchPrivacyRule<AppViewer, ReadOnlyEntClient, WidgetWriteCandidate>[] create,
                    BatchPrivacyRule<AppViewer, ReadOnlyEntClient, WidgetUpdateRuleInput>[] update,
                    BatchPrivacyRule<AppViewer, ReadOnlyEntClient, DeleteRuleInput<Widget, WidgetWriteCandidate>>[] delete
                ) {
                    scope.load();
                    scope.load(load[0]);
                    scope.load(load[0], load[1]);
                    scope.load(load);
                    scope.create(create[0], create[1]);
                    scope.create(create);
                    scope.update(update[0], update[1]);
                    scope.update(update);
                    scope.delete(delete[0], delete[1]);
                    scope.delete(delete);
                    PrivacyRule<AppViewer, ReadOnlyEntClient, Widget> scalar = (context, item) -> PrivacyDecision.Continue.INSTANCE;
                    scope.load(scalar);
                    scope.load(scalar, load[0], scalar);
                    scope.load(
                        (context, batch) -> batch.decideEach(item -> PrivacyDecision.Allow.INSTANCE),
                        (context, batch) -> batch.decideEach(item -> PrivacyDecision.Continue.INSTANCE)
                    );
                }

                public static void validation(
                    WidgetValidationScope scope,
                    BatchValidationRule<ReadOnlyEntClient, WidgetWriteCandidate>[] create,
                    BatchValidationRule<ReadOnlyEntClient, WidgetUpdateRuleInput>[] update,
                    BatchValidationRule<ReadOnlyEntClient, DeleteRuleInput<Widget, WidgetWriteCandidate>>[] delete
                ) {
                    scope.create();
                    scope.create(create[0]);
                    scope.create(create[0], create[1]);
                    scope.create(create);
                    scope.update(update[0], update[1]);
                    scope.update(update);
                    scope.delete(delete[0], delete[1]);
                    scope.delete(delete);
                    ValidationRule<ReadOnlyEntClient, WidgetWriteCandidate> scalar = (context, item) -> ValidationDecision.Valid.INSTANCE;
                    scope.create(scalar);
                    scope.create(scalar, create[0], scalar);
                    scope.create(
                        (context, batch) -> batch.decideEach(item -> ValidationDecision.Valid.INSTANCE),
                        (context, batch) -> batch.decideEach(item -> ValidationDecision.Valid.INSTANCE)
                    );
                }
            }
            """.trimIndent(),
        ))

        assertEquals(KotlinCompilation.ExitCode.OK, result.exitCode, result.messages)
    }

    @Test
    fun `a rule typed for one operation cannot register for another`() {
        // Each pair is a rule's item type and a registration method that takes a different item type.
        val itemTypesAndWrongOperations = listOf(
            "WidgetUpdateRuleInput" to "create",
            "WidgetWriteCandidate" to "update",
            "WidgetWriteCandidate" to "delete",
        )
        val sources = itemTypesAndWrongOperations.flatMapIndexed { index, (itemType, operation) ->
            listOf(
                source("WrongPrivacyOperation$index", """
                    fun invalidPrivacy$index(
                        scope: WidgetPrivacyScope,
                        rule: BatchPrivacyRule<AppViewer, ReadOnlyEntClient, $itemType>,
                    ) {
                        scope.$operation(*arrayOf(rule))
                    }
                """.trimIndent()),
                source("WrongValidationOperation$index", """
                    fun invalidValidation$index(
                        scope: WidgetValidationScope,
                        rule: BatchValidationRule<ReadOnlyEntClient, $itemType>,
                    ) {
                        scope.$operation(*arrayOf(rule))
                    }
                """.trimIndent()),
            )
        }

        val result = compile(*sources.toTypedArray())

        assertEquals(KotlinCompilation.ExitCode.COMPILATION_ERROR, result.exitCode, result.messages)
        for (index in itemTypesAndWrongOperations.indices) {
            for (name in listOf("WrongPrivacyOperation$index", "WrongValidationOperation$index")) {
                assertTrue(
                    result.messages.lineSequence().any { it.startsWith("e:") && "$name.kt:" in it && "mismatch" in it },
                    result.messages,
                )
            }
        }
    }

    @Test
    fun `mixed scalar and batch registrations preserve order duplicates and empty inputs`() {
        val result = compile(source("RegistrationOrder", """
            fun verifyRegistrationOrder() {
                val scalarPrivacy = PrivacyRule<AppViewer, ReadOnlyEntClient, Widget> { _, _ ->
                    error("registration must not evaluate rules")
                }
                val firstPrivacy: BatchPrivacyRule<AppViewer, ReadOnlyEntClient, Widget> =
                    batchPrivacyRule { _, _ -> error("not evaluated") }
                val secondPrivacy: BatchPrivacyRule<AppViewer, ReadOnlyEntClient, Widget> =
                    batchPrivacyRule { _, _ -> error("not evaluated") }
                val privacyConfig = EntityPrivacyConfig<
                    AppViewer,
                    ReadOnlyEntClient,
                    Widget,
                    WidgetWriteCandidate,
                    WidgetUpdateRuleInput,
                    WidgetDeleteRuleInput,
                >()
                WidgetPrivacyScope(privacyConfig).apply {
                    load(scalarPrivacy)
                    load(firstPrivacy, secondPrivacy)
                    load(*arrayOf(secondPrivacy, firstPrivacy))
                    load(firstPrivacy, scalarPrivacy)
                    load(scalarPrivacy, secondPrivacy, scalarPrivacy)
                    load(*emptyArray<BatchPrivacyRule<AppViewer, ReadOnlyEntClient, Widget>>())
                    load()
                }
                assertEquals(
                    listOf(
                        scalarPrivacy,
                        firstPrivacy, secondPrivacy,
                        secondPrivacy, firstPrivacy,
                        firstPrivacy, scalarPrivacy,
                        scalarPrivacy, secondPrivacy, scalarPrivacy,
                    ),
                    privacyConfig.loadRules,
                    "privacy registration order",
                )

                val scalarValidation = ValidationRule<ReadOnlyEntClient, WidgetWriteCandidate> { _, _ ->
                    error("registration must not evaluate rules")
                }
                val firstValidation: BatchValidationRule<ReadOnlyEntClient, WidgetWriteCandidate> =
                    batchValidationRule { _, _ -> error("not evaluated") }
                val secondValidation: BatchValidationRule<ReadOnlyEntClient, WidgetWriteCandidate> =
                    batchValidationRule { _, _ -> error("not evaluated") }
                val validationConfig = EntityValidationConfig<
                    ReadOnlyEntClient,
                    WidgetWriteCandidate,
                    WidgetUpdateRuleInput,
                    WidgetDeleteRuleInput,
                >()
                WidgetValidationScope(validationConfig).apply {
                    create(scalarValidation)
                    create(firstValidation, secondValidation)
                    create(*arrayOf(secondValidation, firstValidation))
                    create(firstValidation, scalarValidation)
                    create(scalarValidation, secondValidation, scalarValidation)
                    create(*emptyArray<BatchValidationRule<ReadOnlyEntClient, WidgetWriteCandidate>>())
                    create()
                }
                assertEquals(
                    listOf(
                        scalarValidation,
                        firstValidation, secondValidation,
                        secondValidation, firstValidation,
                        firstValidation, scalarValidation,
                        scalarValidation, secondValidation, scalarValidation,
                    ),
                    validationConfig.createRules,
                    "validation registration order",
                )
            }
        """.trimIndent()))

        assertEquals(KotlinCompilation.ExitCode.OK, result.exitCode, result.messages)
        try {
            result.classLoader.loadClass("com.example.app.RegistrationOrderKt")
                .getMethod("verifyRegistrationOrder").invoke(null)
        } catch (failure: InvocationTargetException) {
            throw failure.targetException
        }
    }
}
