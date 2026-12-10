package entkt.codegen.validation

import entkt.schema.EntId
import entkt.schema.EntSchema
import entkt.schema.OnDelete
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertIs

class ThroughLinkJunctionGeneratedIdRuleTest {

    private class Post : EntSchema("posts", clientName = "posts") {
        override val id = EntId.long()
        val tags by manyToMany<Tag>().throughLink<PostTag>(PostTag::post, PostTag::tag)
    }

    private class Tag : EntSchema("tags", clientName = "tags") {
        override val id = EntId.long()
    }

    /** A junction whose id each test chooses. */
    private class PostTag(override val id: EntId) : EntSchema("post_tags", clientName = "postTags") {
        val post by belongsTo<Post>("post_id").onDelete(OnDelete.CASCADE)
        val tag by belongsTo<Tag>("tag_id").onDelete(OnDelete.CASCADE)
        val byPostAndTag = index("idx_post_tags_post_tag", post.fk, tag.fk).unique()
    }

    @Test
    fun `a junction with a database-generated id is valid`() {
        val result = validate(PostTag(EntId.long()))

        assertEquals(SchemaValidationResult.Valid, result)
    }

    @Test
    fun `a junction with a client-generated uuid id is valid`() {
        val result = validate(PostTag(EntId.uuid()))

        assertEquals(SchemaValidationResult.Valid, result)
    }

    @Test
    fun `a junction whose id the caller provides is reported`() {
        val result = validate(PostTag(EntId.string()))

        assertIs<SchemaValidationResult.Invalid>(result)
        assertContains(result.reasons.single(), "junction id strategy is EXPLICIT (caller-provided id)")
    }

    private fun validate(junction: PostTag): SchemaValidationResult {
        val schemas = listOf(Post(), Tag(), junction)
        EntSchema.resolveEdges(schemas)

        return ThroughLinkJunctionGeneratedIdRule.validate(schemas)
    }
}
