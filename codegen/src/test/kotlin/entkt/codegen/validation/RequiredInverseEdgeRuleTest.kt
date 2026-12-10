package entkt.codegen.validation

import entkt.schema.BelongsToBuilder
import entkt.schema.EntId
import entkt.schema.EntSchema
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertIs

class RequiredInverseEdgeRuleTest {

    private class User : EntSchema("users", clientName = "users") {
        override val id = EntId.long()
        val posts by hasMany<Post>()
        val profile by hasOne<Profile>()
    }

    /** A target whose edge back to [User] takes the modifiers a test gives it. */
    private class Post(
        modifyAuthor: (BelongsToBuilder<User>) -> BelongsToBuilder<User>,
    ) : EntSchema("posts", clientName = "posts") {
        override val id = EntId.long()
        val author by modifyAuthor(belongsTo<User>("author_id"))
    }

    /** A target whose unique edge back to [User] takes the modifiers a test gives it. */
    private class Profile(
        modifyUser: (BelongsToBuilder<User>) -> BelongsToBuilder<User>,
    ) : EntSchema("profiles", clientName = "profiles") {
        override val id = EntId.long()
        val user by modifyUser(belongsTo<User>("user_id").uniqueIndex())
    }

    private class Team : EntSchema("teams", clientName = "teams") {
        override val id = EntId.long()
        val members by hasMany<Member>()
    }

    /** A target with no edge back to [Team] at all. */
    private class Member : EntSchema("members", clientName = "members") {
        override val id = EntId.long()
    }

    @Test
    fun `edges that a belongsTo on the target names are valid`() {
        val result = validate(
            post = Post { it.inverse(User::posts) },
            profile = Profile { it.inverse(User::profile) },
        )

        assertEquals(SchemaValidationResult.Valid, result)
    }

    @Test
    fun `a hasMany that the target's belongsTo does not name is reported`() {
        val result = validate(
            post = Post { it },
            profile = Profile { it.inverse(User::profile) },
        )

        assertIs<SchemaValidationResult.Invalid>(result)
        assertContains(
            result.reasons.single(),
            "Schema 'User': edge 'posts' (storage 'posts') is a HasMany edge, but no belongsTo edge on 'Post' names " +
                "it as its inverse. Add .inverse(User::posts) to the belongsTo<User>(...) edge on 'Post'.",
        )
    }

    @Test
    fun `a hasOne that the target's belongsTo does not name is reported`() {
        val result = validate(
            post = Post { it.inverse(User::posts) },
            profile = Profile { it },
        )

        assertIs<SchemaValidationResult.Invalid>(result)
        assertContains(
            result.reasons.single(),
            "Schema 'User': edge 'profile' (storage 'profile') is a HasOne edge, but no belongsTo edge on " +
                "'Profile' names it as its inverse",
        )
    }

    @Test
    fun `a hasMany whose target has no belongsTo is reported`() {
        val team = Team()
        EntSchema.resolveEdges(listOf(team, Member()))

        val result = RequiredInverseEdgeRule.validate(team)

        assertIs<SchemaValidationResult.Invalid>(result)
        assertContains(
            result.reasons.single(),
            "Schema 'Team': edge 'members' (storage 'members') is a HasMany edge, but no belongsTo edge on " +
                "'Member' names it as its inverse",
        )
    }

    private fun validate(post: Post, profile: Profile): SchemaValidationResult {
        val user = User()
        EntSchema.resolveEdges(listOf(user, post, profile))

        return RequiredInverseEdgeRule.validate(user)
    }
}
