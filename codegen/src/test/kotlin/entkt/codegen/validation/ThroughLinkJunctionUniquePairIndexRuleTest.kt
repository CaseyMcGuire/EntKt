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

class ThroughLinkJunctionUniquePairIndexRuleTest {

    private class Post : EntSchema("posts", clientName = "posts") {
        override val id = EntId.long()
        val tags by manyToMany<Tag>().throughLink<PostTag>(PostTag::post, PostTag::tag)
    }

    private class Tag : EntSchema("tags", clientName = "tags") {
        override val id = EntId.long()
    }

    /** A junction whose indexes each test declares. */
    private class PostTag(declareIndexes: PostTag.() -> Unit) : EntSchema("post_tags", clientName = "postTags") {
        override val id = EntId.long()
        val post by belongsTo<Post>("post_id").onDelete(OnDelete.CASCADE)
        val tag by belongsTo<Tag>("tag_id").onDelete(OnDelete.CASCADE)

        init {
            declareIndexes()
        }

        fun declareIndex(name: String, vararg columns: IndexableColumn): IndexBuilder = index(name, *columns)
    }

    @Test
    fun `a unique index on the two keys is valid`() {
        val result = validate(PostTag { declareIndex("idx_post_tags_post_tag", post.fk, tag.fk).unique() })

        assertEquals(SchemaValidationResult.Valid, result)
    }

    @Test
    fun `a unique index on the two keys in the other order is valid`() {
        val result = validate(PostTag { declareIndex("idx_post_tags_tag_post", tag.fk, post.fk).unique() })

        assertEquals(SchemaValidationResult.Valid, result)
    }

    @Test
    fun `a junction with no index is reported`() {
        val result = validate(PostTag { })

        assertIs<SchemaValidationResult.Invalid>(result)
        val reason = result.reasons.single()
        assertContains(reason, "junction is missing a non-partial unique composite index")
        assertContains(reason, "pair (post_id, tag_id)")
    }

    @Test
    fun `an index on the two keys that is not unique is reported`() {
        val result = validate(PostTag { declareIndex("idx_post_tags_post_tag", post.fk, tag.fk) })

        assertIs<SchemaValidationResult.Invalid>(result)
        assertContains(result.reasons.single(), "junction is missing a non-partial unique composite index")
    }

    @Test
    fun `a partial unique index on the two keys is reported`() {
        val result = validate(
            PostTag { declareIndex("idx_post_tags_post_tag", post.fk, tag.fk).unique().where("post_id > 0") },
        )

        assertIs<SchemaValidationResult.Invalid>(result)
        assertContains(result.reasons.single(), "junction is missing a non-partial unique composite index")
    }

    private fun validate(junction: PostTag): SchemaValidationResult {
        val schemas = listOf(Post(), Tag(), junction)
        EntSchema.resolveEdges(schemas)

        return ThroughLinkJunctionUniquePairIndexRule.validate(schemas)
    }
}
