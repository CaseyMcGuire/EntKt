package entkt.codegen.validation

import entkt.schema.EntId
import entkt.schema.EntSchema
import entkt.schema.IndexableColumn
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertIs

class NamedIndexDistinctColumnsRuleTest {

    /** A schema whose named index lists the columns a test picks. */
    private class Record(
        pickColumns: Record.() -> List<IndexableColumn>,
    ) : EntSchema("records", clientName = "records") {
        override val id = EntId.long()
        val code by string("code")
        val region by string("region")
        val byCode by index("idx_records_code", *pickColumns().toTypedArray())
    }

    @Test
    fun `a named index over different columns is valid`() {
        val result = NamedIndexDistinctColumnsRule.validate(Record { listOf(code, region) })

        assertEquals(SchemaValidationResult.Valid, result)
    }

    @Test
    fun `a named index that lists one column twice is reported`() {
        val result = NamedIndexDistinctColumnsRule.validate(Record { listOf(code, code) })

        assertIs<SchemaValidationResult.Invalid>(result)
        assertContains(
            result.reasons.single(),
            "Schema 'Record': named index accessor 'byCode' for index 'idx_records_code' would have duplicate " +
                "parameters",
        )
    }
}
