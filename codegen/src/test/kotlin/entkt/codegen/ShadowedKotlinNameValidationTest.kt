package entkt.codegen

import entkt.codegen.validation.SchemaValidationResult
import entkt.schema.EntId
import entkt.schema.EntSchema
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertTrue

// Deliberately named after Kotlin declarations that generated sources
// reference through default imports. Legal Kotlin class declarations —
// the shadowing only bites inside the generated package, which is why
// validation rejects them up front. The bodies avoid the shadowed
// bare names on purpose.
private class Int : EntSchema("int_rows", clientName = "intRows") {
    override val id = EntId.long()

    val label by string("label")
}

private class MutableSet : EntSchema("mutable_set_rows", clientName = "mutableSetRows") {
    override val id = EntId.long()

    val label by string("label")
}

// Conditionally-emitted references count too: the regex validator
// emits `Regex(...)` / `RegexOption.X` only for schemas that use
// `matches(...)`, so the guard cannot be derived from any one
// schema's generated output.
private class Regex : EntSchema("regex_rows", clientName = "regexRows") {
    override val id = EntId.long()

    val label by string("label")
}

private class Plain : EntSchema("plain_rows", clientName = "plainRows") {
    override val id = EntId.long()

    val label by string("label")
}

/**
 * A schema class named after a Kotlin declaration that generated
 * sources reference as a bare, unimported name (`Int`, `MutableSet`,
 * `Regex`, ...) would shadow it wherever an emitter writes the name
 * as raw text — the reference carries no import, so the same-package
 * entity wins over the default import and the output does not
 * compile. Both codegen entry points reject such names up front:
 * `SchemaInspector.validate` collects the diagnostic,
 * `EntGenerator.generate` throws it.
 */
class ShadowedKotlinNameValidationTest {

    private fun assertShadowDiagnostic(errors: List<String>, entityName: String) {
        assertTrue(
            errors.any {
                it.contains("'$entityName'") &&
                    it.contains("Kotlin declaration") &&
                    it.contains("Rename the schema class")
            },
            "expected a shadowed-name diagnostic for '$entityName'; got: $errors",
        )
    }

    @Test
    fun `validate rejects schema names that shadow Kotlin default imports`() {
        val result = SchemaInspector.validate(
            listOf(Int(), MutableSet(), Regex(), Plain()),
        )
        assertIs<SchemaValidationResult.Invalid>(result)
        assertShadowDiagnostic(result.reasons, "Int")
        assertShadowDiagnostic(result.reasons, "MutableSet")
        assertShadowDiagnostic(result.reasons, "Regex")
    }

    @Test
    fun `generate throws the same diagnostic`() {
        val schema = Int()
        val registry = mapOf<kotlin.reflect.KClass<out EntSchema>, EntSchema>(schema::class to schema)
        schema.resolveEdges(registry)
        val ex = assertFailsWith<IllegalStateException> {
            EntGenerator("com.example.ent", TEST_VIEWER_TYPE).generate(listOf(schema))
        }
        assertTrue(
            "Kotlin declaration" in (ex.message ?: ""),
            "expected the shadowed-name diagnostic; got: ${ex.message}",
        )
    }

    @Test
    fun `ordinary schema names pass the shadowed-name check`() {
        val result = SchemaInspector.validate(listOf(Plain()))
        assertEquals(SchemaValidationResult.Valid, result)
    }
}
