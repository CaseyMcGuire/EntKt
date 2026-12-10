package entkt.codegen.validation

import entkt.schema.BelongsToBuilder
import entkt.schema.EntId
import entkt.schema.EntSchema
import entkt.schema.LongFieldBuilder
import entkt.schema.OnDelete
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertIs

class ThroughLinkJunctionNoWriteModifiersRuleTest {

    private class Post : EntSchema("posts", clientName = "posts") {
        override val id = EntId.long()
        val tags by manyToMany<Tag>().throughLink<PostTag>(PostTag::post, PostTag::tag)
    }

    private class Tag : EntSchema("tags", clientName = "tags") {
        override val id = EntId.long()
    }

    /** A junction the rule accepts, unless a test passes a modifier for its source key. */
    private class PostTag(
        modifyPostId: (LongFieldBuilder) -> LongFieldBuilder = { it },
        modifyPost: (BelongsToBuilder<Post>) -> BelongsToBuilder<Post> = { it },
    ) : EntSchema("post_tags", clientName = "postTags") {
        override val id = EntId.long()
        val postId by modifyPostId(long("post_id"))
        val post by modifyPost(belongsTo<Post>("post_id").field(postId).onDelete(OnDelete.CASCADE))
        val tag by belongsTo<Tag>("tag_id").onDelete(OnDelete.CASCADE)
        val byPostAndTag = index("idx_post_tags_post_tag", post.fk, tag.fk).unique()
    }

    private class TimedPost : EntSchema("timed_posts", clientName = "timedPosts") {
        override val id = EntId.long()
        val tags by manyToMany<Tag>().throughLink<TimedPostTag>(TimedPostTag::post, TimedPostTag::tag)
    }

    /** Only an instant field can carry an update default, so this source key is backed by one. */
    private class TimedPostTag : EntSchema("timed_post_tags", clientName = "timedPostTags") {
        override val id = EntId.long()
        val postId by instant("post_id").updateDefaultNow()
        val post by belongsTo<TimedPost>("post_id").field(postId).onDelete(OnDelete.CASCADE)
        val tag by belongsTo<Tag>("tag_id").onDelete(OnDelete.CASCADE)
        val byPostAndTag = index("idx_timed_post_tags_post_tag", post.fk, tag.fk).unique()
    }

    @Test
    fun `a junction without write modifiers is valid`() {
        val result = validate(PostTag())

        assertEquals(SchemaValidationResult.Valid, result)
    }

    @Test
    fun `an immutable junction edge is reported`() {
        val result = validate(PostTag(modifyPost = { it.immutable() }))

        assertIs<SchemaValidationResult.Invalid>(result)
        assertContains(result.reasons.single(), "source FK edge 'post' (storage 'post') is `.immutable()`")
    }

    @Test
    fun `a sensitive backing field is reported`() {
        val result = validate(PostTag(modifyPostId = { it.sensitive() }))

        assertIs<SchemaValidationResult.Invalid>(result)
        assertContains(
            result.reasons.single(),
            "source FK backing field 'postId' (column 'post_id') is `.sensitive()`",
        )
    }

    @Test
    fun `a default on a backing field is reported`() {
        val result = validate(PostTag(modifyPostId = { it.default(1L) }))

        assertIs<SchemaValidationResult.Invalid>(result)
        assertContains(
            result.reasons.single(),
            "source FK backing field 'postId' (column 'post_id') has a `.default(...)`",
        )
    }

    @Test
    fun `an immutable backing field is reported`() {
        val result = validate(PostTag(modifyPostId = { it.immutable() }))

        assertIs<SchemaValidationResult.Invalid>(result)
        assertContains(
            result.reasons.single(),
            "source FK backing field 'postId' (column 'post_id') is `.immutable()`",
        )
    }

    @Test
    fun `an update default on a backing field is reported`() {
        val schemas = listOf(TimedPost(), Tag(), TimedPostTag())
        EntSchema.resolveEdges(schemas)

        val result = ThroughLinkJunctionNoWriteModifiersRule.validate(schemas)

        assertIs<SchemaValidationResult.Invalid>(result)
        assertContains(
            result.reasons.single(),
            "source FK backing field 'postId' (column 'post_id') has an `.updateDefault(...)`",
        )
    }

    private fun validate(junction: PostTag): SchemaValidationResult {
        val schemas = listOf(Post(), Tag(), junction)
        EntSchema.resolveEdges(schemas)

        return ThroughLinkJunctionNoWriteModifiersRule.validate(schemas)
    }
}
