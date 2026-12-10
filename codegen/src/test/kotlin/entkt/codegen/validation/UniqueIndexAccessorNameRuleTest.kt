package entkt.codegen.validation

import entkt.schema.EntId
import entkt.schema.EntSchema
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertIs

class UniqueIndexAccessorNameRuleTest {

    private class Owner : EntSchema("owners", clientName = "owners") {
        override val id = EntId.long()
    }

    /** A named index whose name nothing else in the `indexes` object uses. */
    private class Shipment : EntSchema("shipments", clientName = "shipments") {
        override val id = EntId.long()
        val trackingCode by string("tracking_code")
        val byTrackingCode by index("idx_shipments_tracking_code", trackingCode)
    }

    /** A named index called `ownerId`, which is also the helper of the foreign key column it starts with. */
    private class Pet : EntSchema("pets", clientName = "pets") {
        override val id = EntId.long()
        val owner by belongsTo<Owner>("owner_id")
        val position by int("position")
        val ownerId by index("idx_pets_owner_position", owner.fk, position)
    }

    /** A named index called `wait`, which every object already has. */
    private class Task : EntSchema("tasks", clientName = "tasks") {
        override val id = EntId.long()
        val duration by long("duration")
        val wait by index("idx_tasks_duration", duration)
    }

    @Test
    fun `a named index with a name of its own is valid`() {
        val result = validate(Shipment())

        assertEquals(SchemaValidationResult.Valid, result)
    }

    @Test
    fun `a named index called like a column helper is reported`() {
        val result = validate(Pet())

        assertIs<SchemaValidationResult.Invalid>(result)
        assertContains(
            result.reasons.single(),
            "Schema 'Pet': named index accessor 'ownerId' for index 'idx_pets_owner_position' collides with " +
                "column helper 'ownerId' in the indexes namespace",
        )
    }

    @Test
    fun `a named index called like a member of every indexes object is reported`() {
        val result = validate(Task())

        assertIs<SchemaValidationResult.Invalid>(result)
        assertContains(
            result.reasons.single(),
            "Schema 'Task': named index accessor 'wait' for index 'idx_tasks_duration' collides with " +
                "existing member 'wait' in the indexes namespace",
        )
    }

    private fun validate(schema: EntSchema): SchemaValidationResult {
        EntSchema.resolveEdges(listOf(Owner(), schema))

        return UniqueIndexAccessorNameRule.validate(schema)
    }
}
