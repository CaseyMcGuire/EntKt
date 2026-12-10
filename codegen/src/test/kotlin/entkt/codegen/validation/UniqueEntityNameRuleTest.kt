package entkt.codegen.validation

import entkt.schema.EntId
import entkt.schema.EntSchema
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertIs

class UniqueEntityNameRuleTest {

    private class Author : EntSchema("authors", clientName = "authors") {
        override val id = EntId.int()
    }

    private class Post : EntSchema("posts", clientName = "posts") {
        override val id = EntId.int()
    }

    /** Two schema classes can share a simple name only from different scopes. */
    private object Blog {
        class Comment : EntSchema("blog_comments", clientName = "blogComments") {
            override val id = EntId.int()
        }
    }

    private object Forum {
        class Comment : EntSchema("forum_comments", clientName = "forumComments") {
            override val id = EntId.int()
        }
    }

    @Test
    fun `schema classes with different names are valid`() {
        val result = UniqueEntityNameRule.validate(listOf(Author(), Post()))

        assertEquals(SchemaValidationResult.Valid, result)
    }

    @Test
    fun `two schema classes that share a name are reported`() {
        val result = UniqueEntityNameRule.validate(listOf(Blog.Comment(), Forum.Comment()))

        assertIs<SchemaValidationResult.Invalid>(result)
        assertContains(
            result.reasons.single(),
            "Multiple schemas share the name 'Comment' (tables: blog_comments, forum_comments)",
        )
    }
}
