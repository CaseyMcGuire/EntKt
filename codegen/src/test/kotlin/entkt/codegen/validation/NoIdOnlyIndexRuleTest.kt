package entkt.codegen.validation

import entkt.schema.EntId
import entkt.schema.EntSchema
import entkt.schema.IndexBuilder
import entkt.schema.IndexableColumn
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertIs

class NoIdOnlyIndexRuleTest {

    /** A schema whose indexes each test declares. */
    private class Account(declareIndexes: Account.() -> Unit) : EntSchema("accounts", clientName = "accounts") {
        override val id = EntId.long()
        val name by string("name")

        init {
            declareIndexes()
        }

        fun declareIndex(name: String, vararg columns: IndexableColumn): IndexBuilder = index(name, *columns)
    }

    /** A schema with a field that wrongly takes the primary key's column name, and an index on that field. */
    private class Import : EntSchema("imports", clientName = "imports") {
        override val id = EntId.long()
        val legacyId by string("id")
        val byLegacyId = index("idx_imports_legacy_id", legacyId)
    }

    @Test
    fun `an index on the id and another column is valid`() {
        val result = NoIdOnlyIndexRule.validate(Account { declareIndex("idx_accounts_name_id", name, id) })

        assertEquals(SchemaValidationResult.Valid, result)
    }

    @Test
    fun `a partial index on the id alone is valid`() {
        val result = NoIdOnlyIndexRule.validate(Account { declareIndex("idx_accounts_named", id).where("name <> ''") })

        assertEquals(SchemaValidationResult.Valid, result)
    }

    @Test
    fun `an index on a field whose column is named id is not reported`() {
        val result = NoIdOnlyIndexRule.validate(Import())

        assertEquals(SchemaValidationResult.Valid, result)
    }

    @Test
    fun `an index on the id alone is reported`() {
        val result = NoIdOnlyIndexRule.validate(Account { declareIndex("idx_accounts_id", id) })

        assertIs<SchemaValidationResult.Invalid>(result)
        assertContains(
            result.reasons.single(),
            "Schema 'Account': index 'idx_accounts_id' covers only the id, which the primary key already indexes",
        )
    }

    @Test
    fun `a unique index on the id alone is reported`() {
        val result = NoIdOnlyIndexRule.validate(Account { declareIndex("idx_accounts_id", id).unique() })

        assertIs<SchemaValidationResult.Invalid>(result)
        assertContains(result.reasons.single(), "index 'idx_accounts_id' covers only the id")
    }
}
