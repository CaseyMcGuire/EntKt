package entkt.codegen.validation

import entkt.schema.EntId
import entkt.schema.EntSchema
import entkt.schema.IndexBuilder
import entkt.schema.IndexableColumn
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertIs

class NoJsonIndexColumnRuleTest {

    private data class Meta(val key: String)

    /** A schema with one JSON column, whose indexes each test declares. */
    private class Document(declareIndexes: Document.() -> Unit) : EntSchema("documents", clientName = "documents") {
        override val id = EntId.long()
        val title by string("title")
        val meta by json("meta", Meta::class)

        init {
            declareIndexes()
        }

        fun declareIndex(name: String, vararg columns: IndexableColumn): IndexBuilder = index(name, *columns)
    }

    @Test
    fun `an index over another column is valid`() {
        val result = NoJsonIndexColumnRule.validate(Document { declareIndex("idx_documents_title", title) })

        assertEquals(SchemaValidationResult.Valid, result)
    }

    @Test
    fun `an index over a JSON column is reported`() {
        val result = NoJsonIndexColumnRule.validate(Document { declareIndex("idx_documents_meta", meta) })

        assertIs<SchemaValidationResult.Invalid>(result)
        assertContains(
            result.reasons.single(),
            "Schema 'Document': index 'idx_documents_meta' includes JSON column 'meta'; JSON columns cannot be indexed",
        )
    }

    @Test
    fun `a unique index over a JSON column is reported`() {
        val result = NoJsonIndexColumnRule.validate(Document { declareIndex("idx_documents_meta", meta).unique() })

        assertIs<SchemaValidationResult.Invalid>(result)
        assertContains(result.reasons.single(), "includes JSON column 'meta'")
    }

    @Test
    fun `an index with a JSON column among others is reported`() {
        val result = NoJsonIndexColumnRule.validate(
            Document { declareIndex("idx_documents_title_meta", title, meta) },
        )

        assertIs<SchemaValidationResult.Invalid>(result)
        assertContains(result.reasons.single(), "index 'idx_documents_title_meta' includes JSON column 'meta'")
    }
}
