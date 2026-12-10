package entkt.codegen.validation

import entkt.schema.EntId
import entkt.schema.EntSchema
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertIs

class BackingFieldTypeRuleTest {

    /** A target whose id takes the type a test gives it. */
    private class Owner(override val id: EntId) : EntSchema("owners", clientName = "owners")

    /** A schema that stores its edge to [Owner] in a long field. */
    private class Pet : EntSchema("pets", clientName = "pets") {
        override val id = EntId.long()
        val ownerId by long("owner_id")
        val owner by belongsTo<Owner>("owner_id").field(ownerId)
    }

    @Test
    fun `a backing field of the target's id type is valid`() {
        val result = validate(ownerId = EntId.long())

        assertEquals(SchemaValidationResult.Valid, result)
    }

    @Test
    fun `a backing field of another type is reported`() {
        val result = validate(ownerId = EntId.uuid())

        assertIs<SchemaValidationResult.Invalid>(result)
        assertContains(
            result.reasons.single(),
            "Schema 'Pet': edge 'owner' (storage 'owner') references .field(\"owner_id\") of type LONG " +
                "but target entity's id type is UUID",
        )
    }

    private fun validate(ownerId: EntId): SchemaValidationResult {
        val pet = Pet()
        EntSchema.resolveEdges(listOf(Owner(ownerId), pet))

        return BackingFieldTypeRule.validate(pet)
    }
}
