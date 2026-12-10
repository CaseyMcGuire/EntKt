package entkt.codegen.validation

import entkt.schema.EntId
import entkt.schema.EntSchema
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertIs

class TableAndColumnNameLengthRuleTest {

    /** A schema whose table, column and index take the names a test gives them. */
    private class Row(
        tableName: String = "rows",
        columnName: String = "value",
        indexName: String = "idx_rows_value",
    ) : EntSchema(tableName, clientName = "rows") {
        override val id = EntId.int()
        val value by string(columnName)
        val byValue = index(indexName, value)
    }

    @Test
    fun `a table name and a column name of 63 bytes are valid`() {
        val result = TableAndColumnNameLengthRule.validate(Row(tableName = "t".repeat(63), columnName = "c".repeat(63)))

        assertEquals(SchemaValidationResult.Valid, result)
    }

    @Test
    fun `a table name of 64 bytes is reported`() {
        val tableName = "t".repeat(64)

        val result = TableAndColumnNameLengthRule.validate(Row(tableName = tableName))

        assertIs<SchemaValidationResult.Invalid>(result)
        val reason = result.reasons.single()
        assertContains(reason, "Schema 'Row': table name '$tableName' is 64 bytes")
        assertContains(reason, "PostgreSQL silently truncates identifiers longer than 63 bytes")
    }

    @Test
    fun `a column name of 64 bytes is reported`() {
        val columnName = "c".repeat(64)

        val result = TableAndColumnNameLengthRule.validate(Row(columnName = columnName))

        assertIs<SchemaValidationResult.Invalid>(result)
        assertContains(result.reasons.single(), "Schema 'Row': column name '$columnName' is 64 bytes")
    }

    @Test
    fun `an index name longer than 63 bytes is not reported`() {
        val result = TableAndColumnNameLengthRule.validate(Row(indexName = "i".repeat(64)))

        assertEquals(SchemaValidationResult.Valid, result)
    }
}
