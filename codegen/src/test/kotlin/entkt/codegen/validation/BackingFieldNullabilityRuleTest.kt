package entkt.codegen.validation

import entkt.schema.BelongsToBuilder
import entkt.schema.EntId
import entkt.schema.EntSchema
import entkt.schema.LongFieldBuilder
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertIs

class BackingFieldNullabilityRuleTest {

    private class Owner : EntSchema("owners", clientName = "owners") {
        override val id = EntId.long()
    }

    /** A required edge stored in a non-null field, unless a test passes a modifier for either. */
    private class Pet(
        modifyOwnerId: (LongFieldBuilder) -> LongFieldBuilder = { it },
        modifyOwner: (BelongsToBuilder<Owner>) -> BelongsToBuilder<Owner> = { it },
    ) : EntSchema("pets", clientName = "pets") {
        override val id = EntId.long()
        val ownerId by modifyOwnerId(long("owner_id"))
        val owner by modifyOwner(belongsTo<Owner>("owner_id").field(ownerId))
    }

    @Test
    fun `a required edge stored in a non-null field is valid`() {
        val result = validate(Pet())

        assertEquals(SchemaValidationResult.Valid, result)
    }

    @Test
    fun `a nullable edge stored in a nullable field is valid`() {
        val result = validate(Pet(modifyOwnerId = { it.nullable() }, modifyOwner = { it.nullable() }))

        assertEquals(SchemaValidationResult.Valid, result)
    }

    @Test
    fun `a required edge stored in a nullable field is reported`() {
        val result = validate(Pet(modifyOwnerId = { it.nullable() }))

        assertIs<SchemaValidationResult.Invalid>(result)
        assertContains(
            result.reasons.single(),
            "Schema 'Pet': edge 'owner' (storage 'owner') is required but its backing field 'ownerId' " +
                "(column 'owner_id') is nullable",
        )
    }

    @Test
    fun `a nullable edge stored in a non-null field is reported`() {
        val result = validate(Pet(modifyOwner = { it.nullable() }))

        assertIs<SchemaValidationResult.Invalid>(result)
        assertContains(
            result.reasons.single(),
            "Schema 'Pet': edge 'owner' (storage 'owner') is nullable but its backing field 'ownerId' " +
                "(column 'owner_id') is non-null",
        )
    }

    private fun validate(pet: Pet): SchemaValidationResult {
        EntSchema.resolveEdges(listOf(Owner(), pet))

        return BackingFieldNullabilityRule.validate(pet)
    }
}
