package entkt.codegen.validation

import entkt.schema.EntId
import entkt.schema.EntSchema
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertIs

class UniqueConstraintNameRuleTest {

    private class Target : EntSchema("targets", clientName = "targets") {
        override val id = EntId.int()
    }

    /** A schema with two edges to [Target]. The first takes the constraint name a test gives it. */
    private class Source(firstConstraintName: String?) : EntSchema("sources", clientName = "sources") {
        override val id = EntId.int()
        val first by belongsTo<Target>("first_id", constraintName = firstConstraintName)
        val second by belongsTo<Target>("second_id")
    }

    @Test
    fun `constraints with their default names are valid`() {
        val result = validate(Source(firstConstraintName = null))

        assertEquals(SchemaValidationResult.Valid, result)
    }

    @Test
    fun `a foreign key named like another one's default name is reported`() {
        val result = validate(Source(firstConstraintName = "fk_sources_second_id"))

        assertIs<SchemaValidationResult.Invalid>(result)
        assertContains(
            result.reasons.single(),
            "Schema 'Source': Table 'sources' would have 2 constraints named 'fk_sources_second_id': " +
                "the foreign key on first_id and the foreign key on second_id",
        )
    }

    @Test
    fun `a foreign key named like the primary key is reported`() {
        val result = validate(Source(firstConstraintName = "sources_pkey"))

        assertIs<SchemaValidationResult.Invalid>(result)
        assertContains(
            result.reasons.single(),
            "Schema 'Source': Table 'sources' would have 2 constraints named 'sources_pkey': " +
                "the primary key and the foreign key on first_id",
        )
    }

    private fun validate(source: Source): SchemaValidationResult {
        EntSchema.resolveEdges(listOf(Target(), source))

        return UniqueConstraintNameRule.validate(source)
    }
}
