package entkt.codegen.validation

import entkt.postgres.vector.VectorMetric
import entkt.postgres.vector.hnsw
import entkt.postgres.vector.ivfflat
import entkt.postgres.vector.postgresVector
import entkt.postgres.vector.postgresVectorIndex
import entkt.schema.EntId
import entkt.schema.EntSchema
import entkt.schema.IndexBuilder
import entkt.schema.IndexableColumn
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertIs

class NoDuplicateIndexRuleTest {

    private class Owner : EntSchema("owners", clientName = "owners") {
        override val id = EntId.long()
    }

    /**
     * A schema whose indexes each test declares. `email` and `owner` are unique, so each already
     * has a unique index on its column.
     */
    private class Account(declareIndexes: Account.() -> Unit) : EntSchema("accounts", clientName = "accounts") {
        override val id = EntId.long()
        val name by string("name")
        val email by string("email").uniqueIndex()
        val owner by belongsTo<Owner>("owner_ref").uniqueIndex()
        val creator by belongsTo<Owner>("creator_ref")
        val embedding by postgresVector("embedding", 4)

        init {
            declareIndexes()
        }

        fun declareIndex(name: String, vararg columns: IndexableColumn): IndexBuilder = index(name, *columns)

        fun declareVectorIndex(name: String): IndexBuilder = postgresVectorIndex(name, embedding)
    }

    @Test
    fun `a schema with no explicit index is valid`() {
        val result = validate { }

        assertEquals(SchemaValidationResult.Valid, result)
    }

    @Test
    fun `two indexes on the same columns are reported`() {
        val result = validate {
            declareIndex("idx_accounts_name", name)
            declareIndex("idx_accounts_name_again", name)
        }

        assertIs<SchemaValidationResult.Invalid>(result)
        val reason = result.reasons.single()
        assertContains(reason, "Schema 'Account': index 'idx_accounts_name_again' has the same columns")
        assertContains(reason, "duplicate semantic indexes are not allowed")
    }

    @Test
    fun `indexes that differ by uniqueness are valid`() {
        val result = validate {
            declareIndex("idx_accounts_name", name)
            declareIndex("idx_accounts_name_unique", name).unique()
        }

        assertEquals(SchemaValidationResult.Valid, result)
    }

    @Test
    fun `indexes that differ by where clause are valid`() {
        val result = validate {
            declareIndex("idx_accounts_named", name).where("name <> ''")
            declareIndex("idx_accounts_owned", name).where("owner_ref > 0")
        }

        assertEquals(SchemaValidationResult.Valid, result)
    }

    @Test
    fun `a unique index repeating a unique field's own index is reported`() {
        val result = validate { declareIndex("idx_accounts_email", email).unique() }

        assertIs<SchemaValidationResult.Invalid>(result)
        assertContains(result.reasons.single(), "index 'idx_accounts_email' has the same columns")
    }

    @Test
    fun `an index on a unique field that is not unique is valid`() {
        val result = validate { declareIndex("idx_accounts_email", email) }

        assertEquals(SchemaValidationResult.Valid, result)
    }

    @Test
    fun `a unique index repeating a unique belongsTo's own index is reported`() {
        val result = validate { declareIndex("idx_accounts_owner", owner.fk).unique() }

        assertIs<SchemaValidationResult.Invalid>(result)
        assertContains(result.reasons.single(), "index 'idx_accounts_owner' has the same columns")
    }

    @Test
    fun `an index on a unique belongsTo that is not unique is valid`() {
        val result = validate { declareIndex("idx_accounts_owner", owner.fk) }

        assertEquals(SchemaValidationResult.Valid, result)
    }

    @Test
    fun `a unique index on a belongsTo that is not unique is valid`() {
        val result = validate { declareIndex("idx_accounts_creator", creator.fk).unique() }

        assertEquals(SchemaValidationResult.Valid, result)
    }

    @Test
    fun `vector indexes that differ by metric are valid`() {
        val result = validate {
            declareVectorIndex("idx_accounts_embedding_cosine").hnsw(VectorMetric.Cosine)
            declareVectorIndex("idx_accounts_embedding_l2").hnsw(VectorMetric.L2)
        }

        assertEquals(SchemaValidationResult.Valid, result)
    }

    @Test
    fun `vector indexes that differ by storage parameters are valid`() {
        val result = validate {
            declareVectorIndex("idx_accounts_embedding_100").ivfflat(VectorMetric.Cosine, lists = 100)
            declareVectorIndex("idx_accounts_embedding_200").ivfflat(VectorMetric.Cosine, lists = 200)
        }

        assertEquals(SchemaValidationResult.Valid, result)
    }

    @Test
    fun `two vector indexes with the same method and metric are reported`() {
        val result = validate {
            declareVectorIndex("idx_accounts_embedding").hnsw(VectorMetric.Cosine)
            declareVectorIndex("idx_accounts_embedding_again").hnsw(VectorMetric.Cosine)
        }

        assertIs<SchemaValidationResult.Invalid>(result)
        assertContains(result.reasons.single(), "index 'idx_accounts_embedding_again' has the same columns")
    }

    private fun validate(declareIndexes: Account.() -> Unit): SchemaValidationResult {
        val account = Account(declareIndexes)
        EntSchema.resolveEdges(listOf(Owner(), account))

        return NoDuplicateIndexRule.validate(account)
    }
}
