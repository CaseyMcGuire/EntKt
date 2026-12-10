package entkt.codegen.validation

import entkt.schema.EntId
import entkt.schema.EntSchema
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertIs

class FieldEdgeAndIndexDeclarationRuleTest {

    private class Article : EntSchema("articles", clientName = "articles") {
        override val id = EntId.long()
        val title by string("title")
    }

    /** `=` builds the field without binding it to the property, so it has no name to generate. */
    private class UnboundArticle : EntSchema("unbound_articles", clientName = "unboundArticles") {
        override val id = EntId.long()

        @Suppress("unused")
        val title = string("title")
    }

    @Test
    fun `a schema with no declaration problems is valid`() {
        val result = FieldEdgeAndIndexDeclarationRule.validate(Article())

        assertEquals(SchemaValidationResult.Valid, result)
    }

    @Test
    fun `the declaration problems a schema finds are reported`() {
        val schema = UnboundArticle()

        val result = FieldEdgeAndIndexDeclarationRule.validate(schema)

        assertIs<SchemaValidationResult.Invalid>(result)
        assertEquals(schema.findDeclarationProblems(), result.reasons)
        assertContains(result.reasons.single(), "field 'title' is registered but not bound to a Kotlin property")
    }
}
