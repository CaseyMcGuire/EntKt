package entkt.codegen.validation

import entkt.schema.EntId
import entkt.schema.EntSchema
import entkt.schema.IndexableColumn
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertIs

class NoRangeColumnNamedQueryRuleTest {

    /** A schema with an ordered column whose property is `query`. A test decides where it sits in the index. */
    private class Search(
        pickColumns: Search.() -> List<IndexableColumn>,
    ) : EntSchema("searches", clientName = "searches") {
        override val id = EntId.long()
        val authorId by long("author_id")
        val query by long("query_col")
        val byColumns = index("idx_searches", *pickColumns().toTypedArray())
    }

    /** A column whose property is `query` but whose type has no range overload. */
    private class Flag : EntSchema("flags", clientName = "flags") {
        override val id = EntId.long()
        val authorId by long("author_id")
        val query by bool("query_col")
        val byAuthorAndQuery = index("idx_flags_author_query", authorId, query)
    }

    @Test
    fun `an ordered column named query at the first stage is valid`() {
        val result = NoRangeColumnNamedQueryRule.validate(Search { listOf(query, authorId) })

        assertEquals(SchemaValidationResult.Valid, result)
    }

    @Test
    fun `a column named query that is not ordered is valid`() {
        val result = NoRangeColumnNamedQueryRule.validate(Flag())

        assertEquals(SchemaValidationResult.Valid, result)
    }

    @Test
    fun `an ordered column named query after another column is reported`() {
        val result = NoRangeColumnNamedQueryRule.validate(Search { listOf(authorId, query) })

        assertIs<SchemaValidationResult.Invalid>(result)
        assertContains(
            result.reasons.single(),
            "Schema 'Search': index helper for ordered column 'query' after prefix [authorId] collides with the " +
                "generated `query { ... }` builder entrypoint",
        )
    }
}
