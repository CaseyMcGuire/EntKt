package entkt.codegen.validation

import entkt.schema.EntId
import entkt.schema.EntSchema
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertIs

class UniqueClientNameRuleTest {

    private class Box : EntSchema("boxes_one", clientName = "boxes") {
        override val id = EntId.int()
    }

    /** A different class and table whose client name is also `boxes`. */
    private class Boxe : EntSchema("boxes_two", clientName = "boxes") {
        override val id = EntId.int()
    }

    private class Crate : EntSchema("crates", clientName = "crates") {
        override val id = EntId.int()
    }

    @Test
    fun `schemas with different client names are valid`() {
        val result = UniqueClientNameRule.validate(listOf(Box(), Crate()))

        assertEquals(SchemaValidationResult.Valid, result)
    }

    @Test
    fun `two schemas with one client name are reported`() {
        val result = UniqueClientNameRule.validate(listOf(Box(), Boxe(), Crate()))

        assertIs<SchemaValidationResult.Invalid>(result)
        assertContains(result.reasons.single(), "schemas 'Box', 'Boxe' all declare clientName = 'boxes'")
    }
}
