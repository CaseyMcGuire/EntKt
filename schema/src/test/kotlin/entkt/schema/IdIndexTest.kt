package entkt.schema

import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

private class IdIndexChat : EntSchema("id_index_chats", clientName = "idIndexChats") {
    override val id = EntId.long()
}

private class IdIndexMessage : EntSchema("id_index_messages", clientName = "idIndexMessages") {
    override val id = EntId.long()
    val chat by belongsTo<IdIndexChat>("chat_id")
    val sentAt by instant("sent_at")

    val idLast = index("idx_id_index_messages_chat_id", chat.fk, id)
    val idFirst = index("idx_id_index_messages_id_chat", id, chat.fk)
    val idInTheMiddle = index("idx_id_index_messages_chat_id_sent", chat.fk, id, sentAt)
}

/**
 * A schema passes its own `id` to `index(...)` to include the id column.
 */
class IdIndexTest {

    private fun resolveEdges(vararg schemas: EntSchema) {
        val registry = schemas.associateBy { it::class }
        schemas.forEach { it.resolveEdges(registry) }
    }

    @Test
    fun `an index can include the id at any position`() {
        val message = IdIndexMessage()
        resolveEdges(message, IdIndexChat())
        assertEquals(emptyList(), message.findDeclarationProblems())

        val columnsByName = message.indexes().associate { it.name to it.fields }

        assertEquals(listOf("chat_id", "id"), columnsByName["idx_id_index_messages_chat_id"])
        assertEquals(listOf("id", "chat_id"), columnsByName["idx_id_index_messages_id_chat"])
        assertEquals(listOf("chat_id", "id", "sent_at"), columnsByName["idx_id_index_messages_chat_id_sent"])
    }

    @Test
    fun `a unique index can include the id`() {
        val schema = object : EntSchema("id_index_unique", clientName = "idIndexUniques") {
            override val id = EntId.long()
            val tenantId by long("tenant_id")
            val byTenant = index("idx_id_index_unique_tenant_id", tenantId, id).unique()
        }
        assertEquals(emptyList(), schema.findDeclarationProblems())

        val index = schema.indexes().single()

        assertEquals(listOf("tenant_id", "id"), index.fields)
        assertTrue(index.unique)
    }

    @Test
    fun `an id that is not the schema's own is reported as a declaration problem`() {
        val schema = object : EntSchema("id_index_foreign", clientName = "idIndexForeigns") {
            override val id = EntId.long()
            val tenantId by long("tenant_id")
            val byTenant = index("idx_id_index_foreign_tenant", tenantId, EntId.uuid())
        }

        val problem = schema.findDeclarationProblems().single()

        assertContains(problem, "idx_id_index_foreign_tenant")
        assertContains(problem, "not this schema's id")
    }

    @Test
    fun `an id declared with a getter is accepted because ids compare by value`() {
        // Each read of this `id` returns a new instance, so comparing by
        // identity would reject the schema's own id.
        val schema = object : EntSchema("id_index_getter", clientName = "idIndexGetters") {
            override val id get() = EntId.long()
            val tenantId by long("tenant_id")
            val byTenant = index("idx_id_index_getter_tenant", tenantId, id)
        }
        assertEquals(emptyList(), schema.findDeclarationProblems())

        assertEquals(listOf("tenant_id", "id"), schema.indexes().single().fields)
    }

    @Test
    fun `an index on the id alone is rejected because the primary key already covers it`() {
        val plain = object : EntSchema("id_index_alone", clientName = "idIndexAlones") {
            override val id = EntId.long()
            val byId = index("idx_id_index_alone", id)
        }
        val unique = object : EntSchema("id_index_alone_unique", clientName = "idIndexAloneUniques") {
            override val id = EntId.long()
            val byId = index("idx_id_index_alone_unique", id).unique()
        }
        resolveEdges(plain, unique)

        for (schema in listOf(plain, unique)) {
            val error = assertFailsWith<IllegalArgumentException> { schema.indexes() }
            assertContains(error.message!!, "covers only the id")
        }
    }

    @Test
    fun `a partial index on the id alone is accepted`() {
        val schema = object : EntSchema("id_index_partial", clientName = "idIndexPartials") {
            override val id = EntId.long()
            val processedAt by instant("processed_at").nullable()
            val pending = index("idx_id_index_partial_pending", id).where("processed_at IS NULL")
        }
        resolveEdges(schema)

        val index = schema.indexes().single()

        assertEquals(listOf("id"), index.fields)
        assertEquals("processed_at IS NULL", index.where)
    }
}
