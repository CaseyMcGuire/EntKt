package entkt.codegen.validation

import entkt.postgres.vector.VectorMetric
import entkt.postgres.vector.hnsw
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

class NoUniqueVectorIndexRuleTest {

    /** A schema with one vector column, whose indexes each test declares. */
    private class Document(declareIndexes: Document.() -> Unit) : EntSchema("documents", clientName = "documents") {
        override val id = EntId.long()
        val title by string("title")
        val embedding by postgresVector("embedding", 4)

        init {
            declareIndexes()
        }

        fun declareIndex(name: String, vararg columns: IndexableColumn): IndexBuilder = index(name, *columns)

        fun declareVectorIndex(name: String): IndexBuilder = postgresVectorIndex(name, embedding)
    }

    @Test
    fun `a vector index that is not unique is valid`() {
        val result = NoUniqueVectorIndexRule.validate(
            Document { declareVectorIndex("idx_documents_embedding").hnsw(VectorMetric.Cosine) },
        )

        assertEquals(SchemaValidationResult.Valid, result)
    }

    @Test
    fun `a unique index on an ordinary column is valid`() {
        val result = NoUniqueVectorIndexRule.validate(Document { declareIndex("idx_documents_title", title).unique() })

        assertEquals(SchemaValidationResult.Valid, result)
    }

    @Test
    fun `a unique vector index is reported`() {
        val result = NoUniqueVectorIndexRule.validate(
            Document { declareVectorIndex("idx_documents_embedding").hnsw(VectorMetric.Cosine).unique() },
        )

        assertIs<SchemaValidationResult.Invalid>(result)
        assertContains(
            result.reasons.single(),
            "Schema 'Document': pgvector index 'idx_documents_embedding' cannot be UNIQUE",
        )
    }
}
