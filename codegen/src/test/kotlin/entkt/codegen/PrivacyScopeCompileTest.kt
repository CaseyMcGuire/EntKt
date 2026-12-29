@file:OptIn(org.jetbrains.kotlin.compiler.plugin.ExperimentalCompilerApi::class)

package entkt.codegen

import com.tschuchort.compiletesting.KotlinCompilation
import com.tschuchort.compiletesting.SourceFile
import entkt.codegen.metadata.EntityGenerationSpec
import entkt.codegen.mutation.EdgeChangesViewGenerator
import entkt.codegen.mutation.PendingEdgeOpsGenerator
import entkt.codegen.mutation.PolicyScopeGenerator
import entkt.codegen.mutation.PrivacyScopeGenerator
import entkt.codegen.mutation.UpdatePatchGenerator
import entkt.codegen.mutation.ValidationGenerator
import entkt.codegen.mutation.WriteCandidateGenerator
import entkt.schema.EntId
import entkt.schema.EntSchema
import kotlin.test.Test
import kotlin.test.assertEquals

class PrivacyScopeCompileTest {
    // Produces EntityPrivacyScope, matching the runtime base name.
    private class Entity : EntSchema("entities", clientName = "entities") {
        override val id = EntId.long()
    }

    private fun generatedSources(): List<SourceFile> {
        val entitySpec = EntityGenerationSpec.from(Entity())
        return listOf(
            WriteCandidateGenerator("com.example.ent").generateFileSpec(entitySpec),
            UpdatePatchGenerator("com.example.ent").generateFileSpec(entitySpec),
            PendingEdgeOpsGenerator("com.example.ent").generateFileSpec(entitySpec),
            EdgeChangesViewGenerator("com.example.ent").generateFileSpec(entitySpec),
            PrivacyScopeGenerator("com.example.ent", TEST_VIEWER).generateFileSpec(entitySpec),
            PolicyScopeGenerator("com.example.ent", TEST_VIEWER).generateFileSpec(entitySpec),
            ValidationGenerator("com.example.ent").generateFileSpec(entitySpec),
        ).toCompileTestSources() + SourceFile.kotlin(
            "PrivacyInputs.kt",
            """
            @file:OptIn(entkt.query.EntktInternal::class)

            package com.example.ent

            import entkt.runtime.entity.EntEntity
            import entkt.runtime.rule.EntRuleClient

            data class Entity(override val id: Long) : EntEntity.LongId
            class ReadOnlyEntClient : EntRuleClient
            class EntityUpdateRuleInput
            class EntityDeleteRuleInput
            """.trimIndent(),
        )
    }

    @Test
    fun `a generated scope keeps its types even when its name matches the runtime class`() {
        val probe = SourceFile.kotlin(
            "PrivacyScopeProbe.kt",
            """
            @file:OptIn(entkt.query.EntktInternal::class)
            package com.example.app

            import com.example.ent.Entity
            import com.example.ent.EntityDeleteRuleInput
            import com.example.ent.EntityPrivacyScope
            import com.example.ent.EntityUpdateRuleInput
            import com.example.ent.EntityWriteCandidate
            import com.example.ent.ReadOnlyEntClient
            import com.example.auth.AppViewer
            import entkt.runtime.privacy.BatchPrivacyRule
            import entkt.runtime.privacy.ContextPrivacyRule
            import entkt.runtime.privacy.EntityPrivacyConfig
            import entkt.runtime.privacy.PrivacyRule
            import entkt.runtime.rule.EntRuleClient

            object PrivacyScopeProbe {
                @JvmStatic
                fun run(): String {
                    val load = PrivacyRule<AppViewer, ReadOnlyEntClient, Entity> { _, _ ->
                        error("not evaluated")
                    }
                    val create = PrivacyRule<AppViewer, ReadOnlyEntClient, EntityWriteCandidate> { _, _ ->
                        error("not evaluated")
                    }
                    val update = PrivacyRule<AppViewer, ReadOnlyEntClient, EntityUpdateRuleInput> { _, _ ->
                        error("not evaluated")
                    }
                    val delete = PrivacyRule<AppViewer, ReadOnlyEntClient, EntityDeleteRuleInput> { _, _ ->
                        error("not evaluated")
                    }
                    val shared = ContextPrivacyRule<AppViewer, EntRuleClient> { error("not evaluated") }
                    val config = EntityPrivacyConfig<
                        AppViewer,
                        ReadOnlyEntClient,
                        Entity,
                        EntityWriteCandidate,
                        EntityUpdateRuleInput,
                        EntityDeleteRuleInput,
                    >()
                    EntityPrivacyScope(config).apply {
                        load(load)
                        load(shared)
                        create(create)
                        create(shared)
                        update(update)
                        update(shared)
                        delete(delete)
                        delete(shared)
                    }

                    val copy = config.deepCopy()
                    val loadRules: List<BatchPrivacyRule<AppViewer, ReadOnlyEntClient, Entity>> =
                        copy.loadRules
                    val createRules: List<BatchPrivacyRule<AppViewer, ReadOnlyEntClient, EntityWriteCandidate>> =
                        copy.createRules
                    val updateRules: List<BatchPrivacyRule<AppViewer, ReadOnlyEntClient, EntityUpdateRuleInput>> =
                        copy.updateRules
                    val deleteRules: List<BatchPrivacyRule<AppViewer, ReadOnlyEntClient, EntityDeleteRuleInput>> =
                        copy.deleteRules
                    check(loadRules.first() === load)
                    check(createRules.first() === create)
                    check(updateRules.first() === update)
                    check(deleteRules.first() === delete)
                    check(loadRules.size == 2)
                    check(createRules.size == 2)
                    check(updateRules.size == 2)
                    check(deleteRules.size == 2)
                    config.loadRules.clear()
                    check(copy.loadRules.first() === load)
                    check(copy.loadRules.size == 2)
                    return "ok"
                }
            }
            """.trimIndent(),
        )
        val result = compileSources(generatedSources() + probe)

        assertEquals(KotlinCompilation.ExitCode.OK, result.exitCode, result.messages)
        val probeClass = result.classLoader.loadClass("com.example.app.PrivacyScopeProbe")
        assertEquals("ok", probeClass.getMethod("run").invoke(null))
    }
}
