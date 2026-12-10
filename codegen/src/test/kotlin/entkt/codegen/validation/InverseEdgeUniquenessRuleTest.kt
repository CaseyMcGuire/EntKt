package entkt.codegen.validation

import entkt.schema.BelongsToBuilder
import entkt.schema.EntId
import entkt.schema.EntSchema
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertIs

class InverseEdgeUniquenessRuleTest {

    private class User : EntSchema("users", clientName = "users") {
        override val id = EntId.long()
        val posts by hasMany<Post>()
        val profile by hasOne<Profile>()
    }

    /** A schema whose edge names a hasMany as its inverse. A test decides whether the edge has a unique index. */
    private class Post(
        modifyAuthor: (BelongsToBuilder<User>) -> BelongsToBuilder<User>,
    ) : EntSchema("posts", clientName = "posts") {
        override val id = EntId.long()
        val author by modifyAuthor(belongsTo<User>("author_id").inverse(User::posts))
    }

    /** A schema whose edge names a hasOne as its inverse. A test decides whether the edge has a unique index. */
    private class Profile(
        modifyUser: (BelongsToBuilder<User>) -> BelongsToBuilder<User>,
    ) : EntSchema("profiles", clientName = "profiles") {
        override val id = EntId.long()
        val user by modifyUser(belongsTo<User>("user_id").inverse(User::profile))
    }

    @Test
    fun `a belongsTo without a unique index that names a hasMany is valid`() {
        val post = Post { it }
        resolveEdges(post, Profile { it.uniqueIndex() })

        val result = InverseEdgeUniquenessRule.validate(post)

        assertEquals(SchemaValidationResult.Valid, result)
    }

    @Test
    fun `a belongsTo with a unique index that names a hasOne is valid`() {
        val profile = Profile { it.uniqueIndex() }
        resolveEdges(Post { it }, profile)

        val result = InverseEdgeUniquenessRule.validate(profile)

        assertEquals(SchemaValidationResult.Valid, result)
    }

    @Test
    fun `a belongsTo with a unique index that names a hasMany is reported`() {
        val post = Post { it.uniqueIndex() }
        resolveEdges(post, Profile { it.uniqueIndex() })

        val result = InverseEdgeUniquenessRule.validate(post)

        assertIs<SchemaValidationResult.Invalid>(result)
        assertContains(
            result.reasons.single(),
            "Schema 'Post': edge 'author': belongsTo has .uniqueIndex() but inverse edge 'posts' is hasMany — " +
                "use hasOne on the inverse or remove .uniqueIndex() from the belongsTo",
        )
    }

    @Test
    fun `a belongsTo without a unique index that names a hasOne is reported`() {
        val profile = Profile { it }
        resolveEdges(Post { it }, profile)

        val result = InverseEdgeUniquenessRule.validate(profile)

        assertIs<SchemaValidationResult.Invalid>(result)
        assertContains(
            result.reasons.single(),
            "Schema 'Profile': edge 'user': inverse edge 'profile' is hasOne, so this belongsTo must have " +
                ".uniqueIndex()",
        )
    }

    private fun resolveEdges(post: Post, profile: Profile) {
        EntSchema.resolveEdges(listOf(User(), post, profile))
    }
}
