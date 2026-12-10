package entkt.codegen.validation

import entkt.schema.BelongsToBuilder
import entkt.schema.EntId
import entkt.schema.EntSchema
import entkt.schema.OnDelete
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertIs

class ThroughLinkJunctionCascadeDeleteRuleTest {

    private class Post : EntSchema("posts", clientName = "posts") {
        override val id = EntId.long()
        val tags by manyToMany<Tag>().throughLink<PostTag>(PostTag::post, PostTag::tag)
    }

    private class Tag : EntSchema("tags", clientName = "tags") {
        override val id = EntId.long()
    }

    /** A junction whose edges cascade on delete, unless a test declares one of them differently. */
    private class PostTag(
        declarePostDelete: (BelongsToBuilder<Post>) -> BelongsToBuilder<Post> = { it.onDelete(OnDelete.CASCADE) },
        declareTagDelete: (BelongsToBuilder<Tag>) -> BelongsToBuilder<Tag> = { it.onDelete(OnDelete.CASCADE) },
    ) : EntSchema("post_tags", clientName = "postTags") {
        override val id = EntId.long()
        val post by declarePostDelete(belongsTo<Post>("post_id"))
        val tag by declareTagDelete(belongsTo<Tag>("tag_id"))
        val byPostAndTag = index("idx_post_tags_post_tag", post.fk, tag.fk).unique()
    }

    @Test
    fun `a junction whose edges both cascade on delete is valid`() {
        val result = validate(PostTag())

        assertEquals(SchemaValidationResult.Valid, result)
    }

    @Test
    fun `a source edge with another delete action is reported`() {
        val result = validate(PostTag(declarePostDelete = { it.onDelete(OnDelete.RESTRICT) }))

        assertIs<SchemaValidationResult.Invalid>(result)
        val reason = result.reasons.single()
        assertContains(reason, "source junction edge 'post' (storage 'post') has onDelete=RESTRICT")
        assertContains(reason, "throughLink requires explicit OnDelete.CASCADE")
    }

    @Test
    fun `a target edge with no delete action is reported`() {
        val result = validate(PostTag(declareTagDelete = { it }))

        assertIs<SchemaValidationResult.Invalid>(result)
        assertContains(result.reasons.single(), "target junction edge 'tag' (storage 'tag') has onDelete=null")
    }

    private fun validate(junction: PostTag): SchemaValidationResult {
        val schemas = listOf(Post(), Tag(), junction)
        EntSchema.resolveEdges(schemas)

        return ThroughLinkJunctionCascadeDeleteRule.validate(schemas)
    }
}
