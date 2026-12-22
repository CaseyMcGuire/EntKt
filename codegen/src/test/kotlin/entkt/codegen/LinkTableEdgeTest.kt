package entkt.codegen

import entkt.codegen.metadata.LinkTableEdge
import entkt.schema.EntId
import entkt.schema.EntSchema
import entkt.schema.FieldType
import entkt.schema.OnDelete
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

// ---------- throughLink schemas ----------

private class HePost : EntSchema("he_posts", clientName = "hePosts") {
    override val id = EntId.long()
    val title by string("title")
    val tags by manyToMany<HeTag>()
        .throughLink<HePostTag>(HePostTag::post, HePostTag::tag)
}

private class HeTag : EntSchema("he_tags", clientName = "heTags") {
    override val id = EntId.uuid()
    val name by string("name")
}

private class HePostTag : EntSchema("he_post_tags", clientName = "hePostTags") {
    override val id = EntId.long()
    val post by belongsTo<HePost>("post_id").onDelete(OnDelete.CASCADE)
    val tag by belongsTo<HeTag>("tag_id").onDelete(OnDelete.CASCADE)
    val pair = index("idx_he_post_tags_post_tag", post.fk, tag.fk).unique()
}

// ---------- throughEntity schema (not a link-table edge) ----------

private class HeTeam : EntSchema("he_teams", clientName = "heTeams") {
    override val id = EntId.long()
    val members by manyToMany<HeMember>()
        .throughEntity<HeMembership>(HeMembership::team, HeMembership::member)
}

private class HeMember : EntSchema("he_members", clientName = "heMembers") {
    override val id = EntId.long()
}

private class HeMembership : EntSchema("he_memberships", clientName = "heMemberships") {
    override val id = EntId.long()
    val joinedAt by instant("joined_at")
    val team by belongsTo<HeTeam>("team_id")
    val member by belongsTo<HeMember>("member_id")
}

// ---------- Two throughLink edges on one source ----------

private class HeDoc : EntSchema("he_docs", clientName = "heDocs") {
    override val id = EntId.long()
    val tags by manyToMany<HeLabel>()
        .throughLink<HeDocTag>(HeDocTag::doc, HeDocTag::tag)
    val labels by manyToMany<HeLabel>()
        .throughLink<HeDocLabel>(HeDocLabel::doc, HeDocLabel::label)
}

private class HeLabel : EntSchema("he_labels", clientName = "heLabels") {
    override val id = EntId.long()
}

private class HeDocTag : EntSchema("he_doc_tags", clientName = "heDocTags") {
    override val id = EntId.long()
    val doc by belongsTo<HeDoc>("doc_id").onDelete(OnDelete.CASCADE)
    val tag by belongsTo<HeLabel>("tag_id").onDelete(OnDelete.CASCADE)
    val pair = index("idx_he_doc_tags_doc_tag", doc.fk, tag.fk).unique()
}

private class HeDocLabel : EntSchema("he_doc_labels", clientName = "heDocLabels") {
    override val id = EntId.long()
    val doc by belongsTo<HeDoc>("doc_id").onDelete(OnDelete.CASCADE)
    val label by belongsTo<HeLabel>("label_id").onDelete(OnDelete.CASCADE)
    val pair = index("idx_he_doc_labels_doc_label", doc.fk, label.fk).unique()
}

class LinkTableEdgeTest {

    @Test
    fun `throughLink edge is a link-table edge and resolves junction shape`() {
        val post = HePost()
        val tag = HeTag()
        val pt = HePostTag()
        EntSchema.resolveEdges(listOf(post, tag, pt))

        val linkTableEdges = LinkTableEdge.allOf(post)
        assertEquals(1, linkTableEdges.size, "expected one link-table edge")

        val tagsEdge = linkTableEdges.single()
        assertEquals("tags", tagsEdge.edgeName)
        assertEquals("tags", tagsEdge.mutatorPropertyName)
        assertEquals("TagsEdgeMutator", tagsEdge.mutatorClassSimpleName)
        assertEquals("he_post_tags", tagsEdge.junctionTable)
        assertEquals("post_id", tagsEdge.junctionSourceColumn)
        assertEquals("tag_id", tagsEdge.junctionTargetColumn)
        assertEquals(FieldType.UUID, tagsEdge.targetIdType)
        // Pin the KotlinPoet TypeName carries the right target id type
        // so downstream codegen can use it directly as the mutator
        // parameter type.
        assertEquals("java.util.UUID", tagsEdge.targetIdTypeName.toString())
    }

    @Test
    fun `throughEntity edge is not a link-table edge`() {
        val team = HeTeam()
        val member = HeMember()
        val membership = HeMembership()
        EntSchema.resolveEdges(listOf(team, member, membership))

        val linkTableEdges = LinkTableEdge.allOf(team)
        assertEquals(emptyList(), linkTableEdges, "throughEntity M2M edges must not appear among the link-table edges")
    }

    @Test
    fun `multiple throughLink edges on one source schema each get their own mutator entry`() {
        val doc = HeDoc()
        val label = HeLabel()
        val docTag = HeDocTag()
        val docLabel = HeDocLabel()
        EntSchema.resolveEdges(listOf(doc, label, docTag, docLabel))

        val linkTableEdges = LinkTableEdge.allOf(doc)
        assertEquals(2, linkTableEdges.size, "expected two link-table edges on HeDoc")

        val byName = linkTableEdges.associateBy { it.edgeName }
        val tags = assertNotNull(byName["tags"])
        val labels = assertNotNull(byName["labels"])

        // Naming follows the source edge, not the target type, so two
        // edges with the same target type don't collide on the mutator
        // class name.
        assertEquals("TagsEdgeMutator", tags.mutatorClassSimpleName)
        assertEquals("LabelsEdgeMutator", labels.mutatorClassSimpleName)
        assertTrue(tags.mutatorClassSimpleName != labels.mutatorClassSimpleName)

        // Each routes to its own junction table.
        assertEquals("he_doc_tags", tags.junctionTable)
        assertEquals("he_doc_labels", labels.junctionTable)
    }

    @Test
    fun `schema with no M2M edges returns empty list`() {
        val target = HeTag()
        EntSchema.resolveEdges(listOf(target))
        assertEquals(emptyList(), LinkTableEdge.allOf(target))
    }

    @Test
    fun `M2M mutators and lookup keys use the relationship declaration`() {
        val post = SnakePost()
        val label = SnakeLabel()
        val pl = SnakePostLabel()
        EntSchema.resolveEdges(listOf(post, label, pl))

        val linkTableEdge = LinkTableEdge.allOf(post).single()
        assertEquals("tags", linkTableEdge.edgeName, "edgeName is the declaration name used for metadata lookup")
        assertEquals(
            "tags", linkTableEdge.mutatorPropertyName,
            "mutatorPropertyName is the edge's Kotlin declaration name",
        )
        assertEquals(
            "TagsEdgeMutator", linkTableEdge.mutatorClassSimpleName,
            "mutator class is the declaration name's generated stem",
        )
    }
}

// The relationship name is independent of the target type and junction table.
private class SnakePost : EntSchema("snake_posts", clientName = "snakePosts") {
    override val id = EntId.long()
    val tags by manyToMany<SnakeLabel>()
        .throughLink<SnakePostLabel>(SnakePostLabel::post, SnakePostLabel::label)
}
private class SnakeLabel : EntSchema("snake_labels", clientName = "snakeLabels") {
    override val id = EntId.long()
}
private class SnakePostLabel : EntSchema("snake_post_labels", clientName = "snakePostLabels") {
    override val id = EntId.long()
    val post by belongsTo<SnakePost>("post_id").onDelete(OnDelete.CASCADE)
    val label by belongsTo<SnakeLabel>("label_id").onDelete(OnDelete.CASCADE)
    val pair = index("idx_snake_post_labels_pair", post.fk, label.fk).unique()
}
