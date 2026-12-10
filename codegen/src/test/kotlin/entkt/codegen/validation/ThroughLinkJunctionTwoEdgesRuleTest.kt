package entkt.codegen.validation

import entkt.schema.EntId
import entkt.schema.EntSchema
import entkt.schema.OnDelete
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertIs

class ThroughLinkJunctionTwoEdgesRuleTest {

    private class Tag : EntSchema("tags", clientName = "tags") {
        override val id = EntId.long()
    }

    private class Tenant : EntSchema("tenants", clientName = "tenants") {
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

    private class TenantedPost : EntSchema("tenanted_posts", clientName = "tenantedPosts") {
        override val id = EntId.long()
        val tags by manyToMany<Tag>().throughLink<TenantedPostTag>(TenantedPostTag::post, TenantedPostTag::tag)
    }

    /** A link table whose author also attached a tenant to each row. */
    private class TenantedPostTag : EntSchema("tenanted_post_tags", clientName = "tenantedPostTags") {
        override val id = EntId.long()
        val post by belongsTo<TenantedPost>("post_id").onDelete(OnDelete.CASCADE)
        val tag by belongsTo<Tag>("tag_id").onDelete(OnDelete.CASCADE)
        val tenant by belongsTo<Tenant>("tenant_id").onDelete(OnDelete.CASCADE)
        val byPostAndTag = index("idx_tenanted_post_tags_post_tag", post.fk, tag.fk).unique()
    }

    private class FieldBackedPost : EntSchema("field_backed_posts", clientName = "fieldBackedPosts") {
        override val id = EntId.long()
        val tags by manyToMany<Tag>()
            .throughLink<FieldBackedPostTag>(FieldBackedPostTag::post, FieldBackedPostTag::tag)
    }

    /** The same extra edge, backed by a declared field, which the payload rule does not count as payload. */
    private class FieldBackedPostTag : EntSchema("field_backed_post_tags", clientName = "fieldBackedPostTags") {
        override val id = EntId.long()
        val tenantId by long("tenant_id_col")
        val post by belongsTo<FieldBackedPost>("post_id").onDelete(OnDelete.CASCADE)
        val tag by belongsTo<Tag>("tag_id").onDelete(OnDelete.CASCADE)
        val tenant by belongsTo<Tenant>("tenant_id_col").field(tenantId).onDelete(OnDelete.CASCADE)
        val byPostAndTag = index("idx_field_backed_post_tags_post_tag", post.fk, tag.fk).unique()
    }

    @Test
    fun `a junction with only its two named edges is valid`() {
        val result = validate(Post(), Tag(), PostTag())

        assertEquals(SchemaValidationResult.Valid, result)
    }

    @Test
    fun `an extra belongsTo edge is reported`() {
        val result = validate(TenantedPost(), Tag(), Tenant(), TenantedPostTag())

        assertIs<SchemaValidationResult.Invalid>(result)
        val reason = result.reasons.single()
        assertContains(reason, "junction declares extra belongsTo edge(s)")
        assertContains(reason, "'tenant' (storage 'tenant', FK column 'tenant_id' → Tenant)")
    }

    @Test
    fun `an extra belongsTo edge backed by a field is reported`() {
        val result = validate(FieldBackedPost(), Tag(), Tenant(), FieldBackedPostTag())

        assertIs<SchemaValidationResult.Invalid>(result)
        val reason = result.reasons.single()
        assertContains(reason, "junction declares extra belongsTo edge(s)")
        assertContains(reason, "'tenant' (storage 'tenant', FK column 'tenant_id_col' → Tenant)")
    }

    private fun validate(vararg schemas: EntSchema): SchemaValidationResult {
        val schemaList = schemas.toList()
        EntSchema.resolveEdges(schemaList)

        return ThroughLinkJunctionTwoEdgesRule.validate(schemaList)
    }
}
