@file:OptIn(
    org.jetbrains.kotlin.compiler.plugin.ExperimentalCompilerApi::class,
    kotlin.ExperimentalUnsignedTypes::class,
)

package entkt.codegen

import com.tschuchort.compiletesting.KotlinCompilation
import com.tschuchort.compiletesting.SourceFile
import entkt.schema.EntId
import entkt.schema.EntSchema
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

// Deliberately NOT @Serializable: the element type of the failing case.
// Top-level so the compiled test classpath (inherited by the snippet
// compilation) carries it as a real class.
data class PlainRect(val x: Int, val y: Int)

private class RectBoard : EntSchema("rect_boards", clientName = "rectBoards") {
    override val id = EntId.long()
    val rects by json<List<PlainRect>>("rects")
}

private class BareBoard : EntSchema("bare_boards", clientName = "bareBoards") {
    override val id = EntId.long()
    val title by string("title")
}

private class BuiltinArrayBoard : EntSchema("builtin_array_boards", clientName = "builtinArrayBoards") {
    override val id = EntId.long()
    val booleans by json<BooleanArray>("booleans")
    val bytes by json<ByteArray>("bytes")
    val chars by json<CharArray>("chars")
    val counts by json<IntArray>("counts")
    val doubles by json<DoubleArray>("doubles")
    val floats by json<FloatArray>("floats")
    val longs by json<LongArray>("longs")
    val shorts by json<ShortArray>("shorts")
    val unsignedBytes by json<UByteArray>("unsigned_bytes")
    val unsignedCounts by json<UIntArray>("unsigned_counts")
    val unsignedLongs by json<ULongArray>("unsigned_longs")
    val unsignedShorts by json<UShortArray>("unsigned_shorts")
    val labels by json<Array<String?>>("labels")
}

/**
 * Compile-fail test for typed JSON's core contract: generated code
 * references statically-resolved serializers
 * (`ListSerializer(PlainRect.serializer())`), so a json type whose classes
 * lack kotlinx serialization support **fails at consumer compile time**
 * rather than as a late read failure. The other JSON tests prove the
 * passing side (integration codegen compiles with `@Serializable` types);
 * this pins the failing side.
 *
 * The whole generated output for the schema is compiled in-process via
 * kctfork with the test classpath inherited, so the snippet sees entkt's
 * runtime/query classes, kotlinx-serialization-core, and the element
 * class itself — everything except the generated serializer that
 * `@Serializable` would have produced.
 */
class JsonCompileFailTest {

    private fun generatedSources(
        schema: EntSchema,
        jsonMapper: String = entkt.runtime.driver.JsonMapperIds.KOTLINX,
    ): List<SourceFile> {
        val registry = mapOf<kotlin.reflect.KClass<out EntSchema>, EntSchema>(schema::class to schema)
        schema.finalize(registry)
        return EntGenerator("com.example.ent", TEST_VIEWER_TYPE, jsonMapper)
            .generate(listOf(SchemaInput(schema)))
            .toCompileTestSources()
    }

    @Test
    fun `control - generated code without a json field compiles`() {
        // Proves the harness itself is sound (classpath, targets, codegen
        // output) so the failing test below can't pass vacuously.
        val result = compileSources(generatedSources(BareBoard()))
        assertEquals(
            KotlinCompilation.ExitCode.OK,
            result.exitCode,
            "Expected the json-free generated code to compile, got:\n${result.messages}",
        )
    }

    @Test
    fun `generated code for built-in arrays compiles`() {
        val result = compileSources(generatedSources(BuiltinArrayBoard()))
        assertEquals(
            KotlinCompilation.ExitCode.OK,
            result.exitCode,
            "Expected generated code for built-in arrays to compile, got:\n${result.messages}",
        )
    }

    @Test
    fun `a json type argument without kotlinx serialization support fails to compile`() {
        val result = compileSources(generatedSources(RectBoard()))
        assertNotEquals(
            KotlinCompilation.ExitCode.OK,
            result.exitCode,
            "Expected generated code for json<List<PlainRect>> to fail compilation " +
                "(PlainRect is not @Serializable) but it succeeded",
        )
        assertTrue(
            "serializer" in result.messages,
            "Expected the error to point at the missing serializer, got:\n${result.messages}",
        )
    }

    @Test
    fun `jackson mode compiles the same schema with no kotlinx serialization support`() {
        // The exact schema the kotlinx-mode test proves CANNOT compile:
        // jackson-mode metadata is mapper-neutral (kotlinClass/kotlinType/kotlinTypeName), so
        // no serializer symbols are referenced and PlainRect needs neither
        // @Serializable nor the serialization compiler plugin.
        val result = compileSources(
            generatedSources(RectBoard(), jsonMapper = entkt.runtime.driver.JsonMapperIds.JACKSON),
        )
        assertEquals(
            KotlinCompilation.ExitCode.OK,
            result.exitCode,
            "Expected jackson-mode generated code for json<List<PlainRect>> to compile, got:\n${result.messages}",
        )
    }
}
