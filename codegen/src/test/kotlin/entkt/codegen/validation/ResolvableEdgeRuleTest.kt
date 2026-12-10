package entkt.codegen.validation

import entkt.schema.EntId
import entkt.schema.EntSchema
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertIs

class ResolvableEdgeRuleTest {

    private class User : EntSchema("users", clientName = "users") {
        override val id = EntId.long()
    }

    private class Post : EntSchema("posts", clientName = "posts") {
        override val id = EntId.long()
        val author by belongsTo<User>("author_id")
    }

    @Test
    fun `an edge whose target is among the schemas is valid`() {
        val result = ResolvableEdgeRule.validate(listOf(User(), Post()))

        assertEquals(SchemaValidationResult.Valid, result)
    }

    @Test
    fun `an edge whose target is not among the schemas is reported`() {
        val result = ResolvableEdgeRule.validate(listOf(Post()))

        assertIs<SchemaValidationResult.Invalid>(result)
        assertContains(
            result.reasons.single(),
            "Schema 'Post': edge 'author': target schema User is not among the schemas",
        )
    }
}
