package entkt.codegen.validation

import entkt.schema.BelongsToBuilder
import entkt.schema.EntId
import entkt.schema.EntSchema
import entkt.schema.OnDelete
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertIs

class ThroughLinkJunctionRequiredEdgesRuleTest {

    private class Post : EntSchema("posts", clientName = "posts") {
        override val id = EntId.long()
        val tags by manyToMany<Tag>().throughLink<PostTag>(PostTag::post, PostTag::tag)
    }

    private class Tag : EntSchema("tags", clientName = "tags") {
        override val id = EntId.long()
    }

    /** A junction the rule accepts, unless a test passes a modifier for one of its edges. */
    private class PostTag(
        modifyPost: (BelongsToBuilder<Post>) -> BelongsToBuilder<Post> = { it },
        modifyTag: (BelongsToBuilder<Tag>) -> BelongsToBuilder<Tag> = { it },
    ) : EntSchema("post_tags", clientName = "postTags") {
        override val id = EntId.long()
        val post by modifyPost(belongsTo<Post>("post_id").onDelete(OnDelete.CASCADE))
        val tag by modifyTag(belongsTo<Tag>("tag_id").onDelete(OnDelete.CASCADE))
        val byPostAndTag = index("idx_post_tags_post_tag", post.fk, tag.fk).unique()
    }

    @Test
    fun `a junction with two required edges is valid`() {
        val result = validate(PostTag())

        assertEquals(SchemaValidationResult.Valid, result)
    }

    @Test
    fun `a nullable source edge is reported`() {
        val result = validate(PostTag(modifyPost = { it.nullable() }))

        assertIs<SchemaValidationResult.Invalid>(result)
        val reason = result.reasons.single()
        assertContains(reason, "source junction edge 'post' (storage 'post') is nullable")
        assertContains(reason, "throughLink requires both junction belongsTo edges to be non-null")
    }

    @Test
    fun `a nullable target edge is reported`() {
        val result = validate(PostTag(modifyTag = { it.nullable() }))

        assertIs<SchemaValidationResult.Invalid>(result)
        assertContains(result.reasons.single(), "target junction edge 'tag' (storage 'tag') is nullable")
    }

    private fun validate(junction: PostTag): SchemaValidationResult {
        val schemas = listOf(Post(), Tag(), junction)
        EntSchema.resolveEdges(schemas)

        return ThroughLinkJunctionRequiredEdgesRule.validate(schemas)
    }
}
