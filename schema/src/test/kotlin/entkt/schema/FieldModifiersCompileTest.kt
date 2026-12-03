@file:OptIn(org.jetbrains.kotlin.compiler.plugin.ExperimentalCompilerApi::class)

package entkt.schema

import com.tschuchort.compiletesting.JvmCompilationResult
import com.tschuchort.compiletesting.KotlinCompilation
import com.tschuchort.compiletesting.SourceFile
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class FieldModifiersCompileTest {
    private fun compile(snippet: String): JvmCompilationResult =
        KotlinCompilation().apply {
            sources = listOf(
                SourceFile.kotlin(
                    "Modifiers.kt",
                    """
                    import entkt.schema.*
                    import entkt.postgres.vector.*

                    enum class Status { OPEN, CLOSED }
                    data class Metadata(val value: String)

                    $snippet
                    """.trimIndent(),
                ),
            )
            inheritClassPath = true
            jvmTarget = "17"
            kotlincArguments = listOf("-Xskip-metadata-version-check")
            messageOutputStream = java.io.OutputStream.nullOutputStream()
        }.compile()

    @Test
    fun `supported modifiers preserve each concrete builder type`() {
        val result = compile(
            """
            class AuditFields(scope: EntMixin.Scope) : EntMixin(scope) {
                val eventKey: StringFieldBuilder by string("event_key").nullable().uniqueIndex().immutable()
            }

            class Document : EntSchema("documents", clientName = "documents") {
                override val id = EntId.long()
                val title: StringFieldBuilder by string("title").nullable().uniqueIndex().default("")
                val active: BoolFieldBuilder by bool("active").nullable().uniqueIndex().default(true)
                val count: IntFieldBuilder by int("count").nullable().uniqueIndex().default(1)
                val total: LongFieldBuilder by long("total").nullable().uniqueIndex().default(1L)
                val score: FloatFieldBuilder by float("score").nullable().uniqueIndex().default(1f)
                val ratio: DoubleFieldBuilder by double("ratio").nullable().uniqueIndex().default(1.0)
                val createdAt: InstantFieldBuilder by instant("created_at").nullable().uniqueIndex().defaultNow()
                val externalId: UuidFieldBuilder by uuid("external_id").nullable().uniqueIndex().immutable()
                val payload: BytesFieldBuilder by bytes("payload").nullable().uniqueIndex().sensitive()
                val status: EnumFieldBuilder<Status> by enum<Status>("status").nullable().uniqueIndex().default(Status.OPEN)
                val metadata: JsonFieldBuilder<Metadata> by json<Metadata>("metadata")
                    .nullable().immutable().sensitive().comment("Metadata")
                val embedding: PgVectorFieldBuilder by postgresVector("embedding", 4)
                    .nullable().immutable().sensitive().comment("Embedding")
                val audit = include(::AuditFields)
            }

            fun binaryHandle(document: Document): FieldHandle<entkt.types.Bytes> = document.payload
            """.trimIndent(),
        )

        assertEquals(KotlinCompilation.ExitCode.OK, result.exitCode, result.messages)
    }

    @Test
    fun `JSON and vector fields reject uniqueness before and after common modifiers`() {
        val declarations = listOf(
            "json<Metadata>(\"value\")",
            "json(\"value\", Metadata::class)",
            "postgresVector(\"value\", 4)",
        )
        for (declaration in declarations) {
            for (modifiers in listOf("", ".nullable().immutable().sensitive().comment(\"Value\")")) {
                val result = compile(
                    """
                    class Document : EntSchema("documents", clientName = "documents") {
                        override val id = EntId.long()
                        val value by $declaration$modifiers.uniqueIndex()
                    }
                    """.trimIndent(),
                )

                assertUniqueIndexUnavailable(result)
            }
        }
    }

    @Test
    fun `the common field builder cannot enable uniqueness`() {
        val result = compile(
            """
            fun configure(builder: FieldBuilder<*, *>) {
                builder.uniqueIndex()
            }
            """.trimIndent(),
        )

        assertUniqueIndexUnavailable(result)
    }

    private fun assertUniqueIndexUnavailable(result: JvmCompilationResult) {
        assertEquals(KotlinCompilation.ExitCode.COMPILATION_ERROR, result.exitCode, result.messages)
        assertTrue(result.messages.contains("Unresolved reference 'uniqueIndex'"), result.messages)
    }
}
