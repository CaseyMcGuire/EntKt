package entkt.integrationtest

import entkt.integrationtest.ent.EntClient
import entkt.integrationtest.support.PostgresTestBase
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/**
 * A `constraintName` passed to `belongsTo` on a schema class reaches the
 * generated schema and, through auto-DDL, the foreign key in the database.
 *
 * `Note.author` declares `fk_note_writer`; `Article.author` declares no name.
 */
class ForeignKeyConstraintNameIntegrationTest : PostgresTestBase() {

    /** The constraint name the generated schema carries for [column] of [table]. */
    private fun generatedConstraintName(table: String, column: String): String? {
        val schema = EntClient.SCHEMAS.single { it.tableName == table }
        val foreignKeyColumn = schema.columns.single { it.name == column }
        return foreignKeyColumn.foreignKey!!.constraintName
    }

    /** The names of the foreign keys on [column] of [table] in the database. */
    private fun storedConstraintNames(table: String, column: String): List<String> =
        dataSource.connection.use { conn ->
            conn.prepareStatement(
                "SELECT c.conname FROM pg_constraint c " +
                    "JOIN pg_attribute a ON a.attrelid = c.conrelid AND a.attnum = c.conkey[1] " +
                    "WHERE c.contype = 'f' AND c.conrelid = to_regclass(?) AND a.attname = ? " +
                    "ORDER BY c.conname",
            ).use { statement ->
                statement.setString(1, table)
                statement.setString(2, column)
                statement.executeQuery().use { rows ->
                    val names = mutableListOf<String>()
                    while (rows.next()) {
                        names.add(rows.getString(1))
                    }
                    names
                }
            }
        }

    @Test
    fun `a declared constraint name reaches the generated schema`() {
        assertEquals("fk_note_writer", generatedConstraintName("notes", "author_id"))
        assertNull(generatedConstraintName("articles", "author_id"))
    }

    @Test
    fun `auto-DDL creates the key under the declared name, and under the default otherwise`() {
        newDriver()

        assertEquals(listOf("fk_note_writer"), storedConstraintNames("notes", "author_id"))
        assertEquals(listOf("fk_articles_author_id"), storedConstraintNames("articles", "author_id"))
    }
}
