package entkt.codegen.validation

import entkt.schema.EntId
import entkt.schema.EntSchema
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertIs

class UniqueIndexStageMethodNameRuleTest {

    private class Owner : EntSchema("owners", clientName = "owners") {
        override val id = EntId.long()
    }

    /** Two indexed columns whose helpers have their own names. */
    private class Toy : EntSchema("toys", clientName = "toys") {
        override val id = EntId.long()
        val owner by belongsTo<Owner>("owner_id")
        val weight by long("weight")
        val byOwner = index("idx_toys_owner", owner.fk)
        val byWeight = index("idx_toys_weight", weight)
    }

    /** The foreign key of `owner` is exposed as `ownerId`, and so is a field on another column. */
    private class Pet : EntSchema("pets", clientName = "pets") {
        override val id = EntId.long()
        val owner by belongsTo<Owner>("owner_id")
        val ownerId by long("owner_ref")
        val byOwner = index("idx_pets_owner", owner.fk)
        val byOwnerRef = index("idx_pets_owner_ref", ownerId)
    }

    @Test
    fun `columns with their own helper names are valid`() {
        val result = validate(Toy())

        assertEquals(SchemaValidationResult.Valid, result)
    }

    @Test
    fun `two columns with one helper name at one stage are reported`() {
        val result = validate(Pet())

        assertIs<SchemaValidationResult.Invalid>(result)
        assertContains(
            result.reasons.single(),
            "Schema 'Pet': index helper name collision on 'ownerId': indexed columns [owner_id, owner_ref] would " +
                "both generate the same stage method at the same index prefix",
        )
    }

    private fun validate(schema: EntSchema): SchemaValidationResult {
        EntSchema.resolveEdges(listOf(Owner(), schema))

        return UniqueIndexStageMethodNameRule.validate(schema)
    }
}
