package entkt.codegen.validation

import entkt.schema.EntId
import entkt.schema.EntSchema
import entkt.schema.IndexBuilder
import entkt.schema.IndexableColumn
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertIs

class NoEmptyIndexRuleTest {

    /** A schema whose indexes each test declares. */
    private class Account(declareIndexes: Account.() -> Unit) : EntSchema("accounts", clientName = "accounts") {
        override val id = EntId.long()
        val name by string("name")

        init {
            declareIndexes()
        }

        fun declareIndex(name: String, vararg columns: IndexableColumn): IndexBuilder = index(name, *columns)
    }

    @Test
    fun `an index with a column is valid`() {
        val result = NoEmptyIndexRule.validate(Account { declareIndex("idx_accounts_name", name) })

        assertEquals(SchemaValidationResult.Valid, result)
    }

    @Test
    fun `an index with no columns is reported`() {
        val result = NoEmptyIndexRule.validate(Account { declareIndex("idx_accounts_empty") })

        assertIs<SchemaValidationResult.Invalid>(result)
        assertContains(
            result.reasons.single(),
            "Schema 'Account': index 'idx_accounts_empty' must have at least one field",
        )
    }
}
