@file:OptIn(org.jetbrains.kotlin.compiler.plugin.ExperimentalCompilerApi::class)

package entkt.codegen

import com.tschuchort.compiletesting.JvmCompilationResult
import com.tschuchort.compiletesting.KotlinCompilation
import com.tschuchort.compiletesting.SourceFile
import kotlin.test.Test
import kotlin.test.assertEquals

/** Checks that the runtime interfaces generated code implements need the opt-in to be implemented by hand. */
class GeneratedOnlyInterfaceCompileTest {

    /** One hand-written implementation of each interface that only generated code should implement. */
    private val interfaceNameToImplementation = linkedMapOf(
        "EntEntity.IntId" to "class HandWritten(override val id: Int) : EntEntity.IntId",
        "EntEntity.LongId" to "class HandWritten(override val id: Long) : EntEntity.LongId",
        "EntEntity.UuidId" to "class HandWritten(override val id: java.util.UUID) : EntEntity.UuidId",
        "EntEntity.StringId" to "class HandWritten(override val id: String) : EntEntity.StringId",
        "WriteCandidate" to "class HandWritten<Entity : EntEntity<*>> : WriteCandidate<Entity>",
        "MutationDraft" to "class HandWritten<Entity : EntEntity<*>> : MutationDraft<Entity>",
        "CreateMutationDraft" to "class HandWritten<Entity : EntEntity<*>> : CreateMutationDraft<Entity>",
        "UpdateMutationDraft" to "class HandWritten<Entity : EntEntity<*>> : UpdateMutationDraft<Entity>",
        "UpdatePendingEdges" to "class HandWritten<Entity : EntEntity<*>> : UpdatePendingEdges<Entity>",
        "EntRuleClient" to "class HandWritten : EntRuleClient",
        "BeforeSaveHookState" to "class HandWritten<Entity : EntEntity<*>> : BeforeSaveHookState<Entity>",
        "BeforeCreateHookState" to "class HandWritten<Entity : EntEntity<*>> : BeforeCreateHookState<Entity>",
        "BeforeUpdateHookState" to "class HandWritten<Entity : EntEntity<*>> : BeforeUpdateHookState<Entity>",
        "UpdateRuleInput" to "class HandWritten<Entity : EntEntity<*>> : UpdateRuleInput<Entity>",
    )

    @Test
    fun `a hand-written implementation does not compile without the opt-in`() {
        val interfaceNamesImplementedWithoutOptIn = mutableListOf<String>()

        for ((interfaceName, implementation) in interfaceNameToImplementation) {
            val result = compile(implementation)
            val errors = result.messages.lineSequence().filter { line -> line.startsWith("e:") }.toList()
            val isRejectedForMissingOptIn =
                errors.size == 1 && errors.single().contains("requires opt-in to be implemented")

            if (!isRejectedForMissingOptIn) {
                interfaceNamesImplementedWithoutOptIn.add(interfaceName)
            }
        }

        assertEquals(emptyList(), interfaceNamesImplementedWithoutOptIn)
    }

    @Test
    fun `a hand-written implementation compiles with the opt-in`() {
        val interfaceNamesRejectedWithOptIn = mutableListOf<String>()

        for ((interfaceName, implementation) in interfaceNameToImplementation) {
            val result = compile("@OptIn(EntktInternal::class)\n$implementation")

            if (result.exitCode != KotlinCompilation.ExitCode.OK) {
                interfaceNamesRejectedWithOptIn.add(interfaceName)
            }
        }

        assertEquals(emptyList(), interfaceNamesRejectedWithOptIn)
    }

    /** Compiles [declaration] as application code that imports the runtime interfaces. */
    private fun compile(declaration: String): JvmCompilationResult {
        val application = SourceFile.kotlin(
            "HandWritten.kt",
            """
            package com.example.app

            import entkt.query.EntktInternal
            import entkt.runtime.entity.EntEntity
            import entkt.runtime.mutation.BeforeCreateHookState
            import entkt.runtime.mutation.BeforeSaveHookState
            import entkt.runtime.mutation.BeforeUpdateHookState
            import entkt.runtime.mutation.CreateMutationDraft
            import entkt.runtime.mutation.MutationDraft
            import entkt.runtime.mutation.UpdateMutationDraft
            import entkt.runtime.mutation.UpdatePendingEdges
            import entkt.runtime.mutation.UpdateRuleInput
            import entkt.runtime.mutation.WriteCandidate
            import entkt.runtime.rule.EntRuleClient

            $declaration
            """.trimIndent(),
        )

        return compileSources(listOf(application))
    }
}
