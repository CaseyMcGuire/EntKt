package entkt.codegen.validation

import entkt.schema.EntId
import entkt.schema.EntSchema
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertIs

class NoClientMemberAsClientNameRuleTest {

    /** A schema whose client name a test chooses. */
    private class Vehicle(clientName: String) : EntSchema("vehicles", clientName = clientName) {
        override val id = EntId.int()
    }

    @Test
    fun `a client name the generated client does not use is valid`() {
        val result = NoClientMemberAsClientNameRule.validate(Vehicle(clientName = "vehicles"))

        assertEquals(SchemaValidationResult.Valid, result)
    }

    @Test
    fun `a client name that is a member of the generated client is reported`() {
        val result = NoClientMemberAsClientNameRule.validate(Vehicle(clientName = "driver"))

        assertIs<SchemaValidationResult.Invalid>(result)
        assertContains(
            result.reasons.single(),
            "schema 'Vehicle' declares clientName = 'driver', which collides " +
                "with a fixed member of the generated client",
        )
    }
}
