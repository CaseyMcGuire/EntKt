package entkt.postgres

import entkt.codegen.SchemaInput
import entkt.codegen.buildEntitySchemas
import entkt.migrations.NormalizedSchema
import entkt.migrations.SchemaDiffer
import entkt.runtime.driver.EntitySchema
import entkt.schema.EntId
import entkt.schema.EntSchema
import javax.sql.DataSource
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private class IdIndexChat : EntSchema("idindex_chats", clientName = "idIndexChats") {
    override val id = EntId.long()
}

private class IdIndexMessage : EntSchema("idindex_messages", clientName = "idIndexMessages") {
    override val id = EntId.long()
    val chat by belongsTo<IdIndexChat>("chat_id")
    val byChat = index("idindex_messages_chat_id_id_idx", chat.fk, id)
}

/**
 * An index that includes the id column is declared with the schema's `id`.
 * These tests pin, against a real server, that the declaration matches a
 * live index: one written by hand, as in a database adopted from another
 * tool, and one created by auto-DDL.
 */
class PostgresIdIndexTest {

    private val dataSource: DataSource = SharedPostgres.dataSource
    private val tables = setOf("idindex_chats", "idindex_messages")

    private fun exec(vararg sql: String) {
        dataSource.connection.use { conn ->
            conn.createStatement().use { stmt -> sql.forEach { stmt.execute(it) } }
        }
    }

    @BeforeTest
    fun dropTables() = exec("DROP TABLE IF EXISTS idindex_messages, idindex_chats CASCADE")

    private fun entitySchemas(): List<EntitySchema> =
        buildEntitySchemas(listOf(SchemaInput(IdIndexChat()), SchemaInput(IdIndexMessage())))

    private fun assertNoDriftAgainstLiveDatabase() {
        val desired = NormalizedSchema.fromEntitySchemas(entitySchemas(), PostgresTypeMapper())
        val current = PostgresIntrospector(dataSource).introspect(tables)
        val diff = SchemaDiffer().diff(desired, current)
        assertTrue(diff.ops.isEmpty(), "expected no auto ops, got: ${diff.ops}")
        assertTrue(diff.manual.isEmpty(), "expected no manual ops, got: ${diff.manual}")
    }

    @Test
    fun `a declared index on a foreign key and the id matches a hand-written one`() {
        exec(
            "CREATE TABLE idindex_chats (id bigserial PRIMARY KEY)",
            "CREATE TABLE idindex_messages (id bigserial PRIMARY KEY, chat_id bigint NOT NULL, " +
                "CONSTRAINT fk_idindex_messages_chat_id FOREIGN KEY (chat_id) REFERENCES idindex_chats (id))",
            "CREATE INDEX idindex_messages_chat_id_id_idx ON idindex_messages (chat_id, id)",
        )

        assertNoDriftAgainstLiveDatabase()
    }

    @Test
    fun `auto-DDL creates the index and it round-trips with no drift`() {
        val driver = PostgresDriver(dataSource, autoDdl = true)
        entitySchemas().forEach { driver.register(it) }

        val live = PostgresIntrospector(dataSource).introspect(tables).tables.getValue("idindex_messages")
        val index = live.indexes.single { it.name == "idindex_messages_chat_id_id_idx" }
        assertEquals(listOf("chat_id", "id"), index.columns)
        assertNoDriftAgainstLiveDatabase()
    }
}
