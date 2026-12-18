package entkt.codegen

import entkt.codegen.manifest.GeneratedClassMemberKind
import entkt.codegen.manifest.GeneratedClassMemberManifestBuilder
import entkt.codegen.metadata.helperEligibleM2MEdges
import entkt.schema.EntId
import entkt.schema.EntSchema
import entkt.schema.OnDelete
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * smoke test for generated-member collision checks's manifest builder. Verifies that
 * representative schemas produce manifest entries on every V1
 * class (entity / companion / mutation interface / create /
 * update / create-view / update-view). The end-to-end collision
 * detection over real schemas lands in.
 */
class GeneratedClassMemberManifestBuilderTest {

    /** Minimal schema with one mutable scalar field. */
    private class Notebook : EntSchema("notebooks", clientName = "notebooks") {
        override val id = EntId.long()
        val title by string("title")
    }

    /** Schema with mutable + immutable scalars + an FK. */
    private class Article : EntSchema("articles", clientName = "articles") {
        override val id = EntId.long()
        val createdAt by instant("created_at").immutable()
        val title by string("title")
        val author by belongsTo<Author>("author_id")
    }

    private class Author : EntSchema("authors", clientName = "authors") {
        override val id = EntId.long()
        val name by string("name")
    }

    /** Schema whose only declaration is a many-to-many edge through a link table. */
    private class LinkPost : EntSchema("link_posts", clientName = "linkPosts") {
        override val id = EntId.long()
        val tags by manyToMany<LinkTag>()
            .throughLink<LinkPostTag>(LinkPostTag::post, LinkPostTag::tag)
    }

    private class LinkTag : EntSchema("link_tags", clientName = "linkTags") {
        override val id = EntId.long()
        val posts by manyToMany<LinkPost>()
            .throughLink<LinkPostTag>(LinkPostTag::tag, LinkPostTag::post)
    }

    private class LinkPostTag : EntSchema("link_post_tags", clientName = "linkPostTags") {
        override val id = EntId.long()
        val post by belongsTo<LinkPost>("post_id").onDelete(OnDelete.CASCADE)
        val tag by belongsTo<LinkTag>("tag_id").onDelete(OnDelete.CASCADE)
        val byPost = index("idx_link_post_tags_post_tag", post.fk, tag.fk).unique()
        val byTag = index("idx_link_post_tags_tag_post", tag.fk, post.fk)
    }

    @Test
    fun `minimal schema populates every V1 class with the expected fixed members`() {
        val schema = Notebook()
        EntSchema.resolveEdges(listOf(schema))

        val manifest = GeneratedClassMemberManifestBuilder.buildManifest(schema)
        val entries = manifest.members
        val byClassName = entries.groupBy { it.className }.mapValues { (_, ms) -> ms.map { it.name }.toSet() }

        // Entity class — id, edges, copy, equals, hashCode, toString,
        // component1..component2 (id + 1 scalar), and the title property.
        assertNotNull(byClassName["Notebook"])
        assertTrue("id" in byClassName["Notebook"]!!)
        assertTrue("edges" in byClassName["Notebook"]!!)
        assertTrue("copy" in byClassName["Notebook"]!!)
        assertTrue("title" in byClassName["Notebook"]!!)
        assertTrue("component1" in byClassName["Notebook"]!!)
        assertTrue("component2" in byClassName["Notebook"]!!)

        assertEquals(
            mapOf(
                "client" to GeneratedClassMemberKind.PROPERTY,
                "driver" to GeneratedClassMemberKind.PROPERTY,
                "entityQuery" to GeneratedClassMemberKind.PROPERTY,
                "readQueryExecutor" to GeneratedClassMemberKind.PROPERTY,
                "queryLimit" to GeneratedClassMemberKind.PROPERTY,
                "queryOffset" to GeneratedClassMemberKind.PROPERTY,
                "all" to GeneratedClassMemberKind.FUNCTION,
                "captureEntityQuery" to GeneratedClassMemberKind.FUNCTION,
                "configure" to GeneratedClassMemberKind.FUNCTION,
                "configureQuery" to GeneratedClassMemberKind.FUNCTION,
                "firstOrNull" to GeneratedClassMemberKind.FUNCTION,
                "forUpdate" to GeneratedClassMemberKind.FUNCTION,
                "limit" to GeneratedClassMemberKind.FUNCTION,
                "offset" to GeneratedClassMemberKind.FUNCTION,
                "orderBy" to GeneratedClassMemberKind.FUNCTION,
                "readOne" to GeneratedClassMemberKind.FUNCTION,
                "resolveEntityQuery" to GeneratedClassMemberKind.FUNCTION,
                "newQuery" to GeneratedClassMemberKind.FUNCTION,
                "traversalQuery" to GeneratedClassMemberKind.FUNCTION,
                "whereAllForInternalUse" to GeneratedClassMemberKind.FUNCTION,
                "where" to GeneratedClassMemberKind.FUNCTION,
            ),
            entries
                .filter { it.className == "NotebookQuery" }
                .associate { it.name to it.kind },
        )

        assertEquals(
            setOf("client", "driver", "self", "where", "orderBy", "limit", "offset",
                "combinedPredicate", "loadEdge", "buildForInternalUse"),
            byClassName["NotebookQueryScope"],
        )

        assertEquals(byClassName.getValue("NotebookQuery") - "forUpdate", byClassName["NotebookReadQuery"])

        // Companion — fixed (fromRow/TABLE/SCHEMA) plus column refs
        // for id + every scalar field.
        assertEquals(
            setOf("fromRow", "TABLE", "SCHEMA", "id", "title"),
            byClassName["Notebook.Companion"],
        )

        // Create drafts contain mutable state plus assignment inspection.
        assertEquals(
            setOf("title", "assignedFields", "isSet"),
            byClassName["NotebookCreateDraft"],
        )

        // Update drafts contain only caller-configurable mutation state.
        // Execution settings and terminals live on the generic runtime
        // PendingUpdateMutation wrapper.
        assertNotNull(byClassName["NotebookUpdateDraft"])
        assertEquals(setOf("title", "dirtyFields"), byClassName["NotebookUpdateDraft"])
        assertTrue(
            "unsetTitle" !in byClassName["NotebookUpdateDraft"]!!,
            "functional hook transformations must not appear on the mutable update draft",
        )

        assertEquals(
            setOf("title", "setTitle", "unsetTitle", "copy"),
            byClassName["NotebookBeforeSaveState"],
        )
        assertEquals(
            setOf("client", "viewerContext", "title", "setTitle", "unsetTitle", "copy"),
            byClassName["NotebookBeforeCreateState"],
        )
        assertEquals(
            setOf(
                "client", "viewerContext", "before", "pendingEdges",
                "title", "setTitle", "unsetTitle", "copy",
            ),
            byClassName["NotebookBeforeUpdateState"],
        )
    }

    @Test
    fun `schema with immutable field and FK exposes them correctly across classes`() {
        val author = Author()
        val article = Article()
        EntSchema.resolveEdges(listOf(author, article))

        val manifest = GeneratedClassMemberManifestBuilder.buildManifest(article)
        val byClassName = manifest.members.groupBy { it.className }
            .mapValues { (_, ms) -> ms.map { it.name }.toSet() }

        // Entity class carries scalars AND the implicit FK ("authorId").
        val entity = byClassName["Article"]!!
        assertTrue("createdAt" in entity)
        assertTrue("title" in entity)
        assertTrue("authorId" in entity, "implicit FK property should land on entity as authorId")

        val beforeCreate = byClassName["ArticleBeforeCreateState"]!!
        assertTrue("createdAt" in beforeCreate)
        assertTrue("setCreatedAt" in beforeCreate)

        val beforeUpdate = byClassName["ArticleBeforeUpdateState"]!!
        assertTrue("title" in beforeUpdate)
        assertTrue("unsetTitle" in beforeUpdate)
        assertTrue("authorId" in beforeUpdate)
        assertTrue("unsetAuthorId" in beforeUpdate)
        assertTrue("createdAt" !in beforeUpdate)
    }

    @Test
    fun `only the members that come from a field or an edge are not framework members`() {
        val article = Article()
        val linkPost = LinkPost()
        EntSchema.resolveEdges(listOf(Author(), article))
        EntSchema.resolveEdges(listOf(linkPost, LinkTag(), LinkPostTag()))
        // Each schema with every name that its fields and edges give rise to on any generated class.
        val schemaToDeclaredNames = mapOf(
            article to setOf(
                "createdAt", "setCreatedAt", "unsetCreatedAt",
                "title", "setTitle", "unsetTitle",
                "authorId", "setAuthorId", "unsetAuthorId",
                "author", "queryAuthor", "loadAuthor",
            ),
            linkPost to setOf("tags", "queryTags", "loadTags"),
        )
        // The link-table edge is what puts a mutator named `tags` on the update draft.
        assertTrue(helperEligibleM2MEdges(linkPost).isNotEmpty())

        for ((schema, declaredNames) in schemaToDeclaredNames) {
            val manifest = GeneratedClassMemberManifestBuilder.buildManifest(schema, helperEligibleM2MEdges(schema))

            val wronglyMarkedMembers = manifest.members.filter { member ->
                (member.name in declaredNames) == member.isFrameworkMember
            }
            assertEquals(emptyList(), wronglyMarkedMembers, schema.entityName)
        }
    }
}
