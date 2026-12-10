package entkt.codegen.validation

import entkt.schema.BelongsToBuilder
import entkt.schema.EntId
import entkt.schema.EntSchema
import entkt.schema.OnDelete
import entkt.schema.OnUpdate
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertIs

class NoSetNullOnRequiredEdgeRuleTest {

    private class Owner : EntSchema("owners", clientName = "owners") {
        override val id = EntId.long()
    }

    /** A schema whose one edge takes the modifiers a test gives it. */
    private class Pet(
        modifyOwner: (BelongsToBuilder<Owner>) -> BelongsToBuilder<Owner>,
    ) : EntSchema("pets", clientName = "pets") {
        override val id = EntId.long()
        val owner by modifyOwner(belongsTo<Owner>("owner_id"))
    }

    /** A required edge stored in a field the schema declares itself. */
    private class Kennel : EntSchema("kennels", clientName = "kennels") {
        override val id = EntId.long()
        val ownerId by long("owner_id")
        val owner by belongsTo<Owner>("owner_id").field(ownerId).onUpdate(OnUpdate.SET_NULL)
    }

    @Test
    fun `another action on a required edge is valid`() {
        val result = validate(Pet { it.onDelete(OnDelete.CASCADE).onUpdate(OnUpdate.CASCADE) })

        assertEquals(SchemaValidationResult.Valid, result)
    }

    @Test
    fun `SET_NULL on a nullable edge is valid`() {
        val result = validate(Pet { it.nullable().onDelete(OnDelete.SET_NULL).onUpdate(OnUpdate.SET_NULL) })

        assertEquals(SchemaValidationResult.Valid, result)
    }

    @Test
    fun `onDelete SET_NULL on a required edge is reported`() {
        val result = validate(Pet { it.onDelete(OnDelete.SET_NULL) })

        assertIs<SchemaValidationResult.Invalid>(result)
        assertContains(
            result.reasons.single(),
            "Schema 'Pet': onDelete SET_NULL is incompatible with required edges — edge 'owner' cannot be both",
        )
    }

    @Test
    fun `onUpdate SET_NULL on a required edge is reported`() {
        val result = validate(Pet { it.onUpdate(OnUpdate.SET_NULL) })

        assertIs<SchemaValidationResult.Invalid>(result)
        assertContains(
            result.reasons.single(),
            "Schema 'Pet': onUpdate SET_NULL is incompatible with required edges — edge 'owner' cannot be both",
        )
    }

    @Test
    fun `SET_NULL on a required edge backed by a field is reported`() {
        val result = validate(Kennel())

        assertIs<SchemaValidationResult.Invalid>(result)
        assertContains(
            result.reasons.single(),
            "Schema 'Kennel': onUpdate SET_NULL is incompatible with required edges",
        )
    }

    private fun validate(schema: EntSchema): SchemaValidationResult {
        EntSchema.resolveEdges(listOf(Owner(), schema))

        return NoSetNullOnRequiredEdgeRule.validate(schema)
    }
}
