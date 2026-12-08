package entkt.integrationtest

import entkt.integrationtest.ent.EntClient
import entkt.integrationtest.support.PostgresTestBase
import entkt.schema.OnUpdate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/**
 * `.onUpdate(...)` declared on a schema class reaches the generated schema
 * and, through auto-DDL, the foreign key in the database.
 *
 * `Reminder.assignee` declares `OnUpdate.CASCADE`; `Article.author` declares
 * no update action.
 */
class ForeignKeyOnUpdateIntegrationTest : PostgresTestBase() {

    /** The update action the generated schema carries for [column] of [table]. */
    private fun generatedUpdateAction(table: String, column: String): OnUpdate? {
        val schema = EntClient.SCHEMAS.single { it.tableName == table }
        val foreignKeyColumn = schema.columns.single { it.name == column }
        return foreignKeyColumn.foreignKey!!.onUpdate
    }

    /** The `pg_constraint.confupdtype` code stored for [constraintName] on [table]. */
    private fun storedUpdateActionCode(table: String, constraintName: String): String =
        dataSource.connection.use { conn ->
            conn.prepareStatement(
                "SELECT confupdtype FROM pg_constraint WHERE conname = ? AND conrelid = to_regclass(?)",
            ).use { statement ->
                statement.setString(1, constraintName)
                statement.setString(2, table)
                statement.executeQuery().use { rows ->
                    rows.next()
                    rows.getString(1)
                }
            }
        }

    @Test
    fun `a declared onUpdate reaches the generated schema`() {
        assertEquals(OnUpdate.CASCADE, generatedUpdateAction("reminders", "assignee_id"))
        assertNull(generatedUpdateAction("articles", "author_id"))
    }

    @Test
    fun `a declared onUpdate reaches the foreign key that auto-DDL creates`() {
        newDriver()

        // pg_constraint stores CASCADE as 'c' and NO ACTION as 'a'.
        assertEquals("c", storedUpdateActionCode("reminders", "fk_reminders_assignee_id"))
        assertEquals("a", storedUpdateActionCode("articles", "fk_articles_author_id"))
    }
}
