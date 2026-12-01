package entkt.codegen

import entkt.codegen.entity.EntityGenerator
import entkt.codegen.query.IndexHelperGenerator
import entkt.schema.EntId
import entkt.schema.EntSchema
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

private class IdIndexChat : EntSchema("chats", clientName = "idIndexChats") {
    override val id = EntId.long()
}

private class IdIndexMessage : EntSchema("messages", clientName = "idIndexMessages") {
    override val id = EntId.long()
    val chat by belongsTo<IdIndexChat>("chat_id")
    val byChat = index("idx_messages_chat_id_id", chat.fk, id)
}

private class IdIndexToken : EntSchema("tokens", clientName = "idIndexTokens") {
    override val id = EntId.uuid()
    val tenantId by long("tenant_id")
    val byTenant = index("idx_tokens_tenant_id_id", tenantId, id)
}

/**
 * Codegen treats a schema's `id` passed to `index(...)` as the `id` column
 * in validation, explain output, runtime metadata, and index helpers.
 */
class IdIndexCodegenTest {

    private fun inputs(): List<SchemaInput> =
        listOf(SchemaInput(IdIndexChat()), SchemaInput(IdIndexMessage()))

    private fun finalize(vararg schemas: EntSchema) {
        val registry = schemas.associateBy { it::class }
        schemas.forEach { it.finalize(registry) }
    }

    @Test
    fun `schema validation accepts an index that includes the id`() {
        val result = SchemaInspector.validate(inputs())

        assertTrue(result.valid, result.errors.toString())
    }

    @Test
    fun `explain lists the id column and the helper paths that reach it`() {
        val graph = SchemaInspector.explain(inputs())

        val message = graph.schemas.first { it.schemaName == "IdIndexMessage" }
        val index = message.indexes.single { it.name == "idx_messages_chat_id_id" }
        assertEquals(listOf("chat_id", "id"), index.columns)
        assertEquals(
            listOf(
                "indexes.chatId(chatId).query()",
                "indexes.chatId(chatId).id(id).query()",
            ),
            index.helpers,
        )
    }

    @Test
    fun `runtime metadata carries the id column in the index`() {
        val message = buildEntitySchemas(inputs()).single { it.table == "messages" }

        assertEquals(listOf("chat_id", "id"), message.indexes.single().columns)
    }

    @Test
    fun `the generated entity schema names the id column in the index`() {
        val chat = IdIndexChat()
        val message = IdIndexMessage()
        finalize(chat, message)

        val output = EntityGenerator("com.example.ent")
            .generate("Message", message, mapOf(chat to "Chat", message to "Message"))
            .toString()

        assertContains(output, "IndexMetadata(columns = listOf(\"chat_id\", \"id\")")
    }

    @Test
    fun `index helpers expose equality and range stages for the id`() {
        val chat = IdIndexChat()
        val message = IdIndexMessage()
        finalize(chat, message)

        val output = IndexHelperGenerator("com.example.ent", TEST_VIEWER)
            .generate("Message", message, mapOf(chat to "Chat", message to "Message"))!!
            .toString()
            .replace("\\s+".toRegex(), " ")

        assertContains(output, "fun id(id: Long)")
        assertContains(output, "fun id(block: IndexRangeBuilder<Message, Long>")
        assertContains(output, "class ChatIdId internal")
        assertContains(output, "class ChatIdIdRange internal")
    }

    @Test
    fun `a uuid id gets an equality stage and no range block`() {
        // UUID columns are not comparable in the query DSL.
        val token = IdIndexToken()
        finalize(token)

        val output = IndexHelperGenerator("com.example.ent", TEST_VIEWER)
            .generate("Token", token)!!
            .toString()
            .replace("\\s+".toRegex(), " ")

        assertContains(output, "fun id(id: UUID)")
        assertFalse("fun id(block:" in output, output)
    }
}
