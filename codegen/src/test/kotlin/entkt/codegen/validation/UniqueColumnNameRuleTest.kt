package entkt.codegen.validation

import entkt.schema.EntId
import entkt.schema.EntSchema
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertIs

class UniqueColumnNameRuleTest {

    private class Owner : EntSchema("owners", clientName = "owners") {
        override val id = EntId.long()
    }

    /** A schema whose second field takes the column name a test gives it. */
    private class Contact(backupEmailColumnName: String) : EntSchema("contacts", clientName = "contacts") {
        override val id = EntId.long()
        val email by string("email")
        val backupEmail by string(backupEmailColumnName)
    }

    /** A schema with a field and an edge on one column, where only a test decides whether the field backs the edge. */
    private class Pet(isOwnerBackedByField: Boolean) : EntSchema("pets", clientName = "pets") {
        override val id = EntId.long()
        val ownerId by long("owner_id")
        val owner by if (isOwnerBackedByField) {
            belongsTo<Owner>("owner_id").field(ownerId)
        } else {
            belongsTo<Owner>("owner_id")
        }
    }

    /** A schema whose two edges take the column names a test gives them. */
    private class Transfer(
        senderColumnName: String,
        receiverColumnName: String,
    ) : EntSchema("transfers", clientName = "transfers") {
        override val id = EntId.long()
        val sender by belongsTo<Owner>(senderColumnName)
        val receiver by belongsTo<Owner>(receiverColumnName)
    }

    @Test
    fun `columns with different names are valid`() {
        val result = validate(Contact("backup_email"))

        assertEquals(SchemaValidationResult.Valid, result)
    }

    @Test
    fun `two fields with one column name are reported`() {
        val result = validate(Contact("email"))

        assertIs<SchemaValidationResult.Invalid>(result)
        assertContains(
            result.reasons.single(),
            "Schema 'Contact': column 'email' appears more than once — physical column names must be unique",
        )
    }

    @Test
    fun `a field that takes the id's column name is reported`() {
        val result = validate(Contact("id"))

        assertIs<SchemaValidationResult.Invalid>(result)
        assertContains(result.reasons.single(), "Schema 'Contact': column 'id' appears more than once")
    }

    @Test
    fun `a field that backs an edge shares its column with that edge`() {
        val result = validate(Pet(isOwnerBackedByField = true))

        assertEquals(SchemaValidationResult.Valid, result)
    }

    @Test
    fun `a field named like the foreign key of an edge it does not back is reported`() {
        val result = validate(Pet(isOwnerBackedByField = false))

        assertIs<SchemaValidationResult.Invalid>(result)
        assertContains(result.reasons.single(), "Schema 'Pet': column 'owner_id' appears more than once")
    }

    @Test
    fun `two edges with different foreign key columns are valid`() {
        val result = validate(Transfer("sender_id", "receiver_id"))

        assertEquals(SchemaValidationResult.Valid, result)
    }

    @Test
    fun `two edges with one foreign key column are reported`() {
        val result = validate(Transfer("owner_id", "owner_id"))

        assertIs<SchemaValidationResult.Invalid>(result)
        assertContains(result.reasons.single(), "Schema 'Transfer': column 'owner_id' appears more than once")
    }

    private fun validate(schema: EntSchema): SchemaValidationResult {
        EntSchema.resolveEdges(listOf(Owner(), schema))

        return UniqueColumnNameRule.validate(schema)
    }
}
