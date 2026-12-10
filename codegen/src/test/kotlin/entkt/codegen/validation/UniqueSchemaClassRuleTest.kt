package entkt.codegen.validation

import entkt.schema.EntId
import entkt.schema.EntSchema
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertIs

class UniqueSchemaClassRuleTest {

    private class Author : EntSchema("authors", clientName = "authors") {
        override val id = EntId.int()
    }

    private class Post : EntSchema("posts", clientName = "posts") {
        override val id = EntId.int()
    }

    @Test
    fun `one instance of each schema class is valid`() {
        val result = UniqueSchemaClassRule.validate(listOf(Author(), Post()))

        assertEquals(SchemaValidationResult.Valid, result)
    }

    @Test
    fun `two instances of one schema class are reported`() {
        val result = UniqueSchemaClassRule.validate(listOf(Author(), Post(), Author()))

        assertIs<SchemaValidationResult.Invalid>(result)
        assertContains(result.reasons.single(), "Multiple schemas are instances of the same class 'Author'")
    }
}
