package entkt.codegen.validation

import entkt.postgres.vector.VectorMetric
import entkt.postgres.vector.hnsw
import entkt.postgres.vector.postgresVector
import entkt.postgres.vector.postgresVectorIndex
import entkt.schema.EntId
import entkt.schema.EntSchema
import entkt.schema.IndexBuilder
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertIs

class NamedIndexEligibilityRuleTest {

    /** A schema whose named index takes the modifiers a test gives it. */
    private class Record(
        modifyByCode: (IndexBuilder) -> IndexBuilder = { it },
    ) : EntSchema("records", clientName = "records") {
        override val id = EntId.long()
        val code by string("code")
        val byCode by modifyByCode(index("idx_records_code", code))
    }

    /** A named index over a column type that has no equality helpers. */
    private class Blob : EntSchema("blobs", clientName = "blobs") {
        override val id = EntId.long()
        val payload by bytes("payload")
        val byPayload by index("idx_blobs_payload", payload)
    }

    /** A named native index. */
    private class Document : EntSchema("documents", clientName = "documents") {
        override val id = EntId.long()
        val embedding by postgresVector("embedding", 3)
        val byEmbedding by postgresVectorIndex("idx_documents_embedding", embedding).hnsw(VectorMetric.Cosine)
    }

    /** A partial index declared with `=`, so it asks for no named accessor. */
    private class Archive : EntSchema("archives", clientName = "archives") {
        override val id = EntId.long()
        val code by string("code")
        val byCode = index("idx_archives_code", code).where("code <> ''")
    }

    @Test
    fun `a named index with equality helpers is valid`() {
        val result = NamedIndexEligibilityRule.validate(Record())

        assertEquals(SchemaValidationResult.Valid, result)
    }

    @Test
    fun `a partial index declared without a name is valid`() {
        val result = NamedIndexEligibilityRule.validate(Archive())

        assertEquals(SchemaValidationResult.Valid, result)
    }

    @Test
    fun `a named partial index is reported`() {
        val result = NamedIndexEligibilityRule.validate(Record { it.where("code <> ''") })

        assertIs<SchemaValidationResult.Invalid>(result)
        assertContains(
            result.reasons.single(),
            "Schema 'Record': index 'idx_records_code' declared as 'byCode' cannot generate a named accessor: " +
                "partial indexes do not support equality helpers. Use `=` instead of `by`",
        )
    }

    @Test
    fun `a named index over a column type without equality helpers is reported`() {
        val result = NamedIndexEligibilityRule.validate(Blob())

        assertIs<SchemaValidationResult.Invalid>(result)
        assertContains(
            result.reasons.single(),
            "index 'idx_blobs_payload' declared as 'byPayload' cannot generate a named accessor: " +
                "one or more indexed column types do not support equality helpers",
        )
    }

    @Test
    fun `a named native index is reported`() {
        val result = NamedIndexEligibilityRule.validate(Document())

        assertIs<SchemaValidationResult.Invalid>(result)
        assertContains(
            result.reasons.single(),
            "index 'idx_documents_embedding' declared as 'byEmbedding' cannot generate a named accessor: " +
                "native indexes do not support equality helpers",
        )
    }
}
