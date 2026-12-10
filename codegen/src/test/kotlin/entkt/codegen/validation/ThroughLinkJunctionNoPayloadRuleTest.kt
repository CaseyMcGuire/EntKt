package entkt.codegen.validation

import entkt.schema.EntId
import entkt.schema.EntSchema
import entkt.schema.OnDelete
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertIs

class ThroughLinkJunctionNoPayloadRuleTest {

    private class Tag : EntSchema("tags", clientName = "tags") {
        override val id = EntId.long()
    }

    private class Post : EntSchema("posts", clientName = "posts") {
        override val id = EntId.long()
        val tags by manyToMany<Tag>().throughLink<PostTag>(PostTag::post, PostTag::tag)
    }

    private class PostTag : EntSchema("post_tags", clientName = "postTags") {
        override val id = EntId.long()
        val post by belongsTo<Post>("post_id").onDelete(OnDelete.CASCADE)
        val tag by belongsTo<Tag>("tag_id").onDelete(OnDelete.CASCADE)
        val byPostAndTag = index("idx_post_tags_post_tag", post.fk, tag.fk).unique()
    }

    private class NicknamedPost : EntSchema("nicknamed_posts", clientName = "nicknamedPosts") {
        override val id = EntId.long()
        val tags by manyToMany<Tag>().throughLink<NicknamedPostTag>(NicknamedPostTag::post, NicknamedPostTag::tag)
    }

    /** A junction that carries a field of its own besides its two keys. */
    private class NicknamedPostTag : EntSchema("nicknamed_post_tags", clientName = "nicknamedPostTags") {
        override val id = EntId.long()
        val nickname by string("nickname")
        val post by belongsTo<NicknamedPost>("post_id").onDelete(OnDelete.CASCADE)
        val tag by belongsTo<Tag>("tag_id").onDelete(OnDelete.CASCADE)
        val byPostAndTag = index("idx_nicknamed_post_tags_post_tag", post.fk, tag.fk).unique()
    }

    @Test
    fun `a junction with only its two keys is valid`() {
        val result = validate(Post(), Tag(), PostTag())

        assertEquals(SchemaValidationResult.Valid, result)
    }

    @Test
    fun `a payload field is reported`() {
        val result = validate(NicknamedPost(), Tag(), NicknamedPostTag())

        assertIs<SchemaValidationResult.Invalid>(result)
        assertContains(result.reasons.single(), "junction carries payload field(s) 'nickname' (column 'nickname')")
    }

    private fun validate(vararg schemas: EntSchema): SchemaValidationResult {
        val schemaList = schemas.toList()
        EntSchema.resolveEdges(schemaList)

        return ThroughLinkJunctionNoPayloadRule.validate(schemaList)
    }
}
