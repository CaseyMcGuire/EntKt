@file:OptIn(org.jetbrains.kotlin.compiler.plugin.ExperimentalCompilerApi::class)

package entkt.codegen

import com.tschuchort.compiletesting.KotlinCompilation
import com.tschuchort.compiletesting.SourceFile
import entkt.schema.EntId
import entkt.schema.EntSchema
import kotlin.test.Test
import kotlin.test.assertEquals

/** A declared constraint name reaches the compiled schema metadata unchanged, whatever characters it has. */
class ForeignKeyConstraintNameCompileTest {
    private companion object {
        const val UNUSUAL_NAME = "Odd \"Name\" \$1__x"
    }

    private class Owner : EntSchema("owners", clientName = "owners") {
        override val id = EntId.long()
    }

    private class Pet : EntSchema("pets", clientName = "pets") {
        override val id = EntId.long()
        val owner by belongsTo<Owner>("owner_id", constraintName = UNUSUAL_NAME)
    }

    @Test
    fun `a constraint name with quotes and a dollar sign compiles into the generated schema unchanged`() {
        val inputs = listOf(Owner(), Pet()).map(::SchemaInput)
        val generated = EntGenerator("com.example.ent", TEST_VIEWER_TYPE).generate(inputs)
        val application = SourceFile.kotlin(
            "Application.kt",
            """
            package com.example.app
            import com.example.ent.Pet

            fun constraintName(): String? =
                Pet.SCHEMA.columns.single { it.name == "owner_id" }.references!!.constraintName
            """.trimIndent(),
        )

        val result = compileSources(generated.toCompileTestSources() + application)

        assertEquals(KotlinCompilation.ExitCode.OK, result.exitCode, result.messages)
        val compiledName = result.classLoader.loadClass("com.example.app.ApplicationKt")
            .getMethod("constraintName")
            .invoke(null)
        assertEquals(UNUSUAL_NAME, compiledName)
    }
}
