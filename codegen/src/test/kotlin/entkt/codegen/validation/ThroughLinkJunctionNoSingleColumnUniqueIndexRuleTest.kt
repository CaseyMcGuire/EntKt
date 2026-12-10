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

class ThroughLinkJunctionNoSingleColumnUniqueIndexRuleTest {

    private class Post : EntSchema("posts", clientName = "posts") {
        override val id = EntId.long()
        val tags by manyToMany<Tag>().throughLink<PostTag>(PostTag::post, PostTag::tag)
    }

    private class Tag : EntSchema("tags", clientName = "tags") {
        override val id = EntId.long()
    }

    /** A junction with the unique pair index, plus whatever index a test declares. */
    private class PostTag(declareMoreIndexes: PostTag.() -> Unit = { }) :
        EntSchema("post_tags", clientName = "postTags") {
        override val id = EntId.long()
        val post by belongsTo<Post>("post_id").onDelete(OnDelete.CASCADE)
        val tag by belongsTo<Tag>("tag_id").onDelete(OnDelete.CASCADE)
        val byPostAndTag = index("idx_post_tags_post_tag", post.fk, tag.fk).unique()

        init {
            declareMoreIndexes()
        }

        fun declareIndex(name: String, vararg columns: IndexableColumn): IndexBuilder = index(name, *columns)
    }

    @Test
    fun `a junction with only the pair index is valid`() {
        val result = validate(PostTag())

        assertEquals(SchemaValidationResult.Valid, result)
    }

    @Test
    fun `an index on one key that is not unique is valid`() {
        val result = validate(PostTag { declareIndex("idx_post_tags_post", post.fk) })

        assertEquals(SchemaValidationResult.Valid, result)
    }

    @Test
    fun `a unique index on one key is reported`() {
        val result = validate(PostTag { declareIndex("idx_post_tags_post", post.fk).unique() })

        assertIs<SchemaValidationResult.Invalid>(result)
        val reason = result.reasons.single()
        assertContains(reason, "junction declares unique single-column index 'idx_post_tags_post' on 'post_id'")
        assertContains(reason, "turning the M2M into 1:1")
    }

    private fun validate(junction: PostTag): SchemaValidationResult {
        val schemas = listOf(Post(), Tag(), junction)
        EntSchema.resolveEdges(schemas)

        return ThroughLinkJunctionNoSingleColumnUniqueIndexRule.validate(schemas)
    }
}
