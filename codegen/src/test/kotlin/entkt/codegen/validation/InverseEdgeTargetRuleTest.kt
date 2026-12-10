package entkt.codegen.validation

import entkt.schema.EntId
import entkt.schema.EntSchema
import entkt.schema.HasManyHandle
import kotlin.reflect.KProperty1
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertIs

class InverseEdgeTargetRuleTest {

    private class User : EntSchema("users", clientName = "users") {
        override val id = EntId.long()
        val posts by hasMany<Post>()
        val comments by hasMany<Comment>()
    }

    private class Comment : EntSchema("comments", clientName = "comments") {
        override val id = EntId.long()
        val author by belongsTo<User>("author_id").inverse(User::comments)
    }

    /** A post with an edge to its author. A test names the edge on [User] that is its inverse. */
    private class Post(
        inverseEdge: KProperty1<User, HasManyHandle<*>>,
    ) : EntSchema("posts", clientName = "posts") {
        override val id = EntId.long()
        val author by belongsTo<User>("author_id").inverse(inverseEdge)
    }

    @Test
    fun `an inverse edge that targets the belongsTo's schema is valid`() {
        val result = validate(Post(User::posts))

        assertEquals(SchemaValidationResult.Valid, result)
    }

    @Test
    fun `an inverse edge that targets another schema is reported`() {
        val result = validate(Post(User::comments))

        assertIs<SchemaValidationResult.Invalid>(result)
        assertContains(
            result.reasons.single(),
            "Schema 'Post': edge 'author': inverse edge 'comments' targets Comment, not the owning schema Post",
        )
    }

    private fun validate(post: Post): SchemaValidationResult {
        EntSchema.resolveEdges(listOf(User(), Comment(), post))

        return InverseEdgeTargetRule.validate(post)
    }
}
