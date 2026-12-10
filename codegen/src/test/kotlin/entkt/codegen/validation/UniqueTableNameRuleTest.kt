package entkt.codegen.validation

import entkt.schema.EntId
import entkt.schema.EntSchema
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertIs

class UniqueTableNameRuleTest {

    private class Author : EntSchema("people", clientName = "authors") {
        override val id = EntId.int()
    }

    private class Editor : EntSchema("people", clientName = "editors") {
        override val id = EntId.int()
    }

    private class Post : EntSchema("posts", clientName = "posts") {
        override val id = EntId.int()
    }

    @Test
    fun `schemas with different tables are valid`() {
        val result = UniqueTableNameRule.validate(listOf(Author(), Post()))

        assertEquals(SchemaValidationResult.Valid, result)
    }

    @Test
    fun `two schemas that map to one table are reported`() {
        val result = UniqueTableNameRule.validate(listOf(Author(), Editor(), Post()))

        assertIs<SchemaValidationResult.Invalid>(result)
        assertContains(result.reasons.single(), "Multiple schemas map to table 'people': Author, Editor")
    }
}
