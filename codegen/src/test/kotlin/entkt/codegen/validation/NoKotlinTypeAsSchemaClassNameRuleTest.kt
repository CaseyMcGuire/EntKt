package entkt.codegen.validation

import entkt.schema.EntId
import entkt.schema.EntSchema
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertIs

class NoKotlinTypeAsSchemaClassNameRuleTest {

    // These classes are named after Kotlin declarations that generated sources write without an
    // import. They are legal here; the shadowing only bites inside the generated package. Nothing
    // else in this file may use the bare names they hide.
    private class Int : EntSchema("int_rows", clientName = "intRows") {
        override val id = EntId.long()
    }

    private class MutableSet : EntSchema("mutable_set_rows", clientName = "mutableSetRows") {
        override val id = EntId.long()
    }

    /** Generated code writes `Regex` only for schemas that use `matches(...)`, and it still counts. */
    private class Regex : EntSchema("regex_rows", clientName = "regexRows") {
        override val id = EntId.long()
    }

    private class Plain : EntSchema("plain_rows", clientName = "plainRows") {
        override val id = EntId.long()
    }

    @Test
    fun `an ordinary schema class name is valid`() {
        val result = NoKotlinTypeAsSchemaClassNameRule.validate(Plain())

        assertEquals(SchemaValidationResult.Valid, result)
    }

    @Test
    fun `a schema class named after a Kotlin declaration is reported`() {
        for (schema in listOf(Int(), MutableSet(), Regex())) {
            val schemaClassName = schema::class.simpleName
            val result = NoKotlinTypeAsSchemaClassNameRule.validate(schema)

            assertIs<SchemaValidationResult.Invalid>(result)
            val reason = result.reasons.single()
            assertContains(
                reason,
                "Schema '$schemaClassName': the schema class is named after the Kotlin declaration '$schemaClassName'",
            )
            assertContains(reason, "Rename the schema class")
        }
    }
}
