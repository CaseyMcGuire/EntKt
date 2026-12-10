package entkt.codegen.validation

import entkt.schema.EntId
import entkt.schema.EntSchema
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertIs

class OneEdgePerBackingFieldRuleTest {

    private class Owner : EntSchema("owners", clientName = "owners") {
        override val id = EntId.long()
    }

    /** Two edges, each stored in its own field. */
    private class Transfer : EntSchema("transfers", clientName = "transfers") {
        override val id = EntId.long()
        val senderId by long("sender_id")
        val receiverId by long("receiver_id")
        val sender by belongsTo<Owner>("sender_id").field(senderId)
        val receiver by belongsTo<Owner>("receiver_id").field(receiverId)
    }

    /** Two edges that both name the one field. */
    private class Handover : EntSchema("handovers", clientName = "handovers") {
        override val id = EntId.long()
        val ownerId by long("owner_id")
        val previousOwner by belongsTo<Owner>("owner_id").field(ownerId)
        val nextOwner by belongsTo<Owner>("owner_id").field(ownerId)
    }

    @Test
    fun `edges stored in different fields are valid`() {
        val result = validate(Transfer())

        assertEquals(SchemaValidationResult.Valid, result)
    }

    @Test
    fun `two edges stored in one field are reported`() {
        val result = validate(Handover())

        assertIs<SchemaValidationResult.Invalid>(result)
        assertContains(
            result.reasons.single(),
            "Schema 'Handover': field 'owner_id' is used as the backing field for both edge 'previousOwner' " +
                "(storage 'previousOwner') and edge 'nextOwner' (storage 'nextOwner')",
        )
    }

    private fun validate(schema: EntSchema): SchemaValidationResult {
        EntSchema.resolveEdges(listOf(Owner(), schema))

        return OneEdgePerBackingFieldRule.validate(schema)
    }
}
