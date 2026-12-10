package entkt.codegen.validation

import entkt.schema.EntId
import entkt.schema.EntSchema
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertIs

class NamedSchemaClassRuleTest {

    private class Thing : EntSchema("things", clientName = "things") {
        override val id = EntId.int()
    }

    @Test
    fun `a named schema class is valid`() {
        val result = NamedSchemaClassRule.validate(Thing())

        assertEquals(SchemaValidationResult.Valid, result)
    }

    @Test
    fun `an anonymous schema class is reported`() {
        val anonymousSchema = object : EntSchema("things", clientName = "things") {
            override val id = EntId.int()
        }

        val result = NamedSchemaClassRule.validate(anonymousSchema)

        assertIs<SchemaValidationResult.Invalid>(result)
        assertContains(result.reasons.single(), "Anonymous schema classes cannot be generated")
    }
}
