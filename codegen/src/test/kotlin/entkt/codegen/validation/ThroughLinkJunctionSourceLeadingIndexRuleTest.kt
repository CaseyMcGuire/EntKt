package entkt.codegen.validation

import entkt.schema.EntId
import entkt.schema.EntSchema
import entkt.schema.IndexBuilder
import entkt.schema.IndexableColumn
import entkt.schema.OnDelete
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertIs

class ThroughLinkJunctionSourceLeadingIndexRuleTest {

    private class User : EntSchema("users", clientName = "users") {
        override val id = EntId.long()
        val groups by manyToMany<Group>().throughLink<Membership>(Membership::user, Membership::group)
    }

    private class Group : EntSchema("groups", clientName = "groups") {
        override val id = EntId.long()
        val users by manyToMany<User>().throughLink<Membership>(Membership::group, Membership::user)
    }

    /** A junction that both sides declare, with the indexes each test declares. */
    private class Membership(declareIndexes: Membership.() -> Unit) :
        EntSchema("memberships", clientName = "memberships") {
        override val id = EntId.long()
        val user by belongsTo<User>("user_id").onDelete(OnDelete.CASCADE)
        val group by belongsTo<Group>("group_id").onDelete(OnDelete.CASCADE)

        init {
            declareIndexes()
        }

        fun declareIndex(name: String, vararg columns: IndexableColumn): IndexBuilder = index(name, *columns)
    }

    private class Post : EntSchema("posts", clientName = "posts") {
        override val id = EntId.long()
        val tags by manyToMany<Tag>().throughLink<PostTag>(PostTag::post, PostTag::tag)
    }

    private class Tag : EntSchema("tags", clientName = "tags") {
        override val id = EntId.long()
    }

    /** A junction that only `Post` declares, whose one index leads with the target key. */
    private class PostTag : EntSchema("post_tags", clientName = "postTags") {
        override val id = EntId.long()
        val post by belongsTo<Post>("post_id").onDelete(OnDelete.CASCADE)
        val tag by belongsTo<Tag>("tag_id").onDelete(OnDelete.CASCADE)
        val byTagAndPost = index("idx_post_tags_tag_post", tag.fk, post.fk).unique()
    }

    @Test
    fun `a two-sided junction with an index leading with each source key is valid`() {
        val membership = Membership {
            declareIndex("idx_memberships_user_group", user.fk, group.fk).unique()
            declareIndex("idx_memberships_group_user", group.fk, user.fk)
        }

        val result = validate(User(), Group(), membership)

        assertEquals(SchemaValidationResult.Valid, result)
    }

    @Test
    fun `a side with no index leading with its source key is reported`() {
        val membership = Membership {
            declareIndex("idx_memberships_user_group", user.fk, group.fk).unique()
        }

        val result = validate(User(), Group(), membership)

        assertIs<SchemaValidationResult.Invalid>(result)
        val reason = result.reasons.single()
        assertContains(reason, "throughLink edge 'Group.users'")
        assertContains(reason, "the junction has no non-partial index leading with 'group_id'")
    }

    @Test
    fun `a partial index does not count as leading with the source key`() {
        val membership = Membership {
            declareIndex("idx_memberships_user_group", user.fk, group.fk).unique()
            declareIndex("idx_memberships_group_user", group.fk, user.fk).where("group_id > 0")
        }

        val result = validate(User(), Group(), membership)

        assertIs<SchemaValidationResult.Invalid>(result)
        assertContains(result.reasons.single(), "the junction has no non-partial index leading with 'group_id'")
    }

    @Test
    fun `a junction declared from one side is exempt`() {
        val result = validate(Post(), Tag(), PostTag())

        assertEquals(SchemaValidationResult.Valid, result)
    }

    private fun validate(vararg schemas: EntSchema): SchemaValidationResult {
        val schemaList = schemas.toList()
        EntSchema.resolveEdges(schemaList)

        return ThroughLinkJunctionSourceLeadingIndexRule.validate(schemaList)
    }
}
