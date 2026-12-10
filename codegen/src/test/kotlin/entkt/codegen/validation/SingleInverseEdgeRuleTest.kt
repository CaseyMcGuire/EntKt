package entkt.codegen.validation

import entkt.schema.BelongsToBuilder
import entkt.schema.EntId
import entkt.schema.EntSchema
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertIs

class SingleInverseEdgeRuleTest {

    private class User : EntSchema("users", clientName = "users") {
        override val id = EntId.long()
        val posts by hasMany<Post>()
        val drafts by hasMany<Post>()
    }

    /** Another schema with an edge named `posts`, so the name alone does not say whose inverse a belongsTo is. */
    private class Org : EntSchema("orgs", clientName = "orgs") {
        override val id = EntId.long()
        val posts by hasMany<Post>()
    }

    /** A target with two edges back to [User]. The first names `posts`; a test decides what the second names. */
    private class Post(
        modifyEditor: (BelongsToBuilder<User>) -> BelongsToBuilder<User>,
    ) : EntSchema("posts", clientName = "posts") {
        override val id = EntId.long()
        val author by belongsTo<User>("author_id").inverse(User::posts)
        val editor by modifyEditor(belongsTo<User>("editor_id"))
        val org by belongsTo<Org>("org_id").inverse(Org::posts)
    }

    @Test
    fun `an edge that one belongsTo names is valid`() {
        val result = validate(Post { it })

        assertEquals(SchemaValidationResult.Valid, result)
    }

    @Test
    fun `two belongsTo edges that name different edges are valid`() {
        val result = validate(Post { it.inverse(User::drafts) })

        assertEquals(SchemaValidationResult.Valid, result)
    }

    @Test
    fun `two belongsTo edges that name one edge are reported`() {
        val result = validate(Post { it.inverse(User::posts) })

        assertIs<SchemaValidationResult.Invalid>(result)
        assertContains(
            result.reasons.single(),
            "Schema 'User': edge 'posts' (storage 'posts') has 2 inverse edges ('author' (storage 'author'), " +
                "'editor' (storage 'editor')) that declare an inverse to 'posts' — this is ambiguous",
        )
    }

    private fun validate(post: Post): SchemaValidationResult {
        val user = User()
        EntSchema.resolveEdges(listOf(user, Org(), post))

        return SingleInverseEdgeRule.validate(user)
    }
}
