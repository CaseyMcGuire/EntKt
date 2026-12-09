package entkt.codegen

import entkt.codegen.validation.SchemaValidationResult
import entkt.schema.EntId
import entkt.schema.EntMixin
import entkt.schema.EntSchema
import entkt.schema.FieldType
import entkt.schema.OnDelete
import entkt.schema.OnUpdate
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

private enum class InspPriority {
    LOW, HIGH;
    override fun toString() = name.lowercase() + "!!"
}

// ── Test schemas ────────────────────────────────────────────────────

private class InspAuthor : EntSchema("authors", clientName = "inspAuthors") {
    override val id = EntId.long()
    val name by string("name")
    val email by string("email").uniqueIndex()
    val posts by hasMany<InspPost>()
    val byEmail = index("idx_authors_email", email)
}

private class InspPost : EntSchema("posts", clientName = "inspPosts") {
    override val id = EntId.long()
    val title by string("title")
    val published by bool("published").default(false)
    val author by belongsTo<InspAuthor>("author_id").inverse(InspAuthor::posts)
}

private class InspProfile : EntSchema("profiles", clientName = "inspProfiles") {
    override val id = EntId.uuid()
    val bio by string("bio").nullable()
    val user by belongsTo<InspProfileUser>("user_id")
        .inverse(InspProfileUser::profile).uniqueIndex()
}

private class InspProfileUser : EntSchema("profile_users", clientName = "inspProfileUsers") {
    override val id = EntId.uuid()
    val name by string("name")
    val profile by hasOne<InspProfile>()
}

private class InspTag : EntSchema("tags", clientName = "inspTags") {
    override val id = EntId.int()
    val label by string("label")
    val articles by manyToMany<InspArticle>()
        .throughEntity<InspArticleTag>(InspArticleTag::tag, InspArticleTag::article)
}

private class InspArticle : EntSchema("articles", clientName = "inspArticles") {
    override val id = EntId.int()
    val title by string("title")
}

private class InspArticleTag : EntSchema("article_tags", clientName = "inspArticleTags") {
    override val id = EntId.int()
    val articleId by int("article_id")
    val tagId by int("tag_id")
    val article by belongsTo<InspArticle>("article_id").field(articleId)
    val tag by belongsTo<InspTag>("tag_id").field(tagId)
}

// Pair-swapped throughLink fixtures: both declared sides are writable.
private class InspLinkPost : EntSchema("link_posts", clientName = "inspLinkPosts") {
    override val id = EntId.long()
    val tags by manyToMany<InspLinkTag>()
        .throughLink<InspLinkPostTag>(InspLinkPostTag::post, InspLinkPostTag::tag)
}
private class InspLinkTag : EntSchema("link_tags", clientName = "inspLinkTags") {
    override val id = EntId.long()
    val posts by manyToMany<InspLinkPost>()
        .throughLink<InspLinkPostTag>(InspLinkPostTag::tag, InspLinkPostTag::post)
}
private class InspLinkPostTag : EntSchema("link_post_tags", clientName = "inspLinkPostTags") {
    override val id = EntId.long()
    val post by belongsTo<InspLinkPost>("post_id").onDelete(OnDelete.CASCADE)
    val tag by belongsTo<InspLinkTag>("tag_id").onDelete(OnDelete.CASCADE)
    val byPost = index("idx_link_post_tags_post_tag", post.fk, tag.fk).unique()
    val byTag = index("idx_link_post_tags_tag_post", tag.fk, post.fk)
}

private class InspTimestamps(scope: EntMixin.Scope) : EntMixin(scope) {
    val createdAt by instant("created_at").defaultNow().immutable()
    val updatedAt by instant("updated_at").defaultNow().updateDefaultNow()
}

private class InspEvent : EntSchema("events", clientName = "inspEvents") {
    override val id = EntId.long()
    val timestamps = include(::InspTimestamps)
    val name by string("name")
    val deletedAt by instant("deleted_at").nullable()
    val byCreatedAt = index("idx_events_created_at", timestamps.createdAt)
    val byDeletedAt = index("idx_events_deleted_at", deletedAt).where("deleted_at IS NULL")
}

// Schema pair for testing edge-driven uniqueness on reused FK fields
private class InspAccountHolder : EntSchema("account_holders", clientName = "inspAccountHolders") {
    override val id = EntId.int()
    val account by hasOne<InspAccount>()
}

private class InspAccount : EntSchema("accounts", clientName = "inspAccounts") {
    override val id = EntId.int()
    val holderId by int("holder_id") // field itself is NOT .uniqueIndex()
    val holder by belongsTo<InspAccountHolder>("holder_id")
        .inverse(InspAccountHolder::account).uniqueIndex().field(holderId)
}

private class InspCascadeParent : EntSchema("cascade_parents", clientName = "inspCascadeParents") {
    override val id = EntId.int()
    val children by hasMany<InspCascadeChild>()
}

private class InspCascadeChild : EntSchema("cascade_children", clientName = "inspCascadeChilds") {
    override val id = EntId.int()
    val parent by belongsTo<InspCascadeParent>("parent_id")
        .inverse(InspCascadeParent::children)
        .onDelete(OnDelete.CASCADE)
}

// ── Tests ───────────────────────────────────────────────────────────

// Two classes with one simple name, which only different scopes allow.
private fun buildFirstTwin(): EntSchema {
    class Twin : EntSchema("first_twins", clientName = "firstTwins") { override val id = EntId.int() }
    return Twin()
}

private fun buildSecondTwin(): EntSchema {
    class Twin : EntSchema("second_twins", clientName = "secondTwins") { override val id = EntId.int() }
    return Twin()
}

class SchemaInspectorTest {

    // ── validate ────────────────────────────────────────────────────

    @Test
    fun `validate passes for a valid schema graph`() {
        val result = SchemaInspector.validate(listOf(InspAuthor(), InspPost()))
        assertEquals(SchemaValidationResult.Valid, result)
    }

    @Test
    fun `validate catches duplicate table names`() {
        class DupA : EntSchema("shared", clientName = "dupAs") { override val id = EntId.int() }
        class DupB : EntSchema("shared", clientName = "dupBs") { override val id = EntId.int() }
        val result = SchemaInspector.validate(listOf(
            DupA(),
            DupB(),
        ))
        assertIs<SchemaValidationResult.Invalid>(result)
        assertContains(result.reasons.first(), "shared")
    }

    @Test
    fun `validate catches two schema classes with one name`() {
        val result = SchemaInspector.validate(listOf(buildFirstTwin(), buildSecondTwin()))
        assertIs<SchemaValidationResult.Invalid>(result)
        assertContains(result.reasons.single(), "Multiple schemas share the name 'Twin'")
    }

    @Test
    fun `validate catches unresolved inverse`() {
        // hasMany with no matching belongsTo on target
        class Orphan : EntSchema("orphans", clientName = "orphans") { override val id = EntId.int() }
        class Parent : EntSchema("parents", clientName = "parents") {
            override val id = EntId.int()
            val orphans by hasMany<Orphan>()
        }
        val result = SchemaInspector.validate(listOf(
            Parent(),
            Orphan(),
        ))
        assertIs<SchemaValidationResult.Invalid>(result)
        assertContains(result.reasons.first(), "inverse")
    }

    @Test
    fun `validate rejects two instances of one schema class`() {
        val result = SchemaInspector.validate(listOf(InspAuthor(), InspAuthor()))
        assertIs<SchemaValidationResult.Invalid>(result)
        assertContains(result.reasons.single(), "instances of the same class 'InspAuthor'")
    }

    @Test
    fun `validate reports an edge whose target is not among the schemas`() {
        val result = SchemaInspector.validate(listOf(InspPost()))
        assertIs<SchemaValidationResult.Invalid>(result)
        assertContains(result.reasons.single(), "target schema InspAuthor not found in registry")
    }

    @Test
    fun `validate reports the declaration problems of every schema`() {
        class First : EntSchema("firsts", clientName = "firsts") {
            override val id = EntId.int()
            @Suppress("unused")
            val label = string("label")
        }
        class Second : EntSchema("seconds", clientName = "seconds") {
            override val id = EntId.int()
            @Suppress("unused")
            val title = string("title")
        }
        val result = SchemaInspector.validate(listOf(First(), Second()))
        assertIs<SchemaValidationResult.Invalid>(result)
        assertEquals(2, result.reasons.size)
        assertContains(result.reasons[0], "Schema 'First': field 'label'")
        assertContains(result.reasons[1], "Schema 'Second': field 'title'")
    }

    @Test
    fun `validate reports a cause once when more than one rule finds it`() {
        // The join rule and the constraint-name rule both fail on the missing inverse.
        class Orphan : EntSchema("orphans", clientName = "orphans") { override val id = EntId.int() }
        class Parent : EntSchema("parents", clientName = "parents") {
            override val id = EntId.int()
            val orphans by hasMany<Orphan>()
        }
        val result = SchemaInspector.validate(listOf(Parent(), Orphan()))
        assertIs<SchemaValidationResult.Invalid>(result)
        assertContains(result.reasons.single(), "inverse")
    }

    @Test
    fun `validate collects multiple errors`() {
        // Two separate schemas each with an unresolved hasMany inverse.
        class TargetA : EntSchema("target_a", clientName = "targetAs") { override val id = EntId.int() }
        class TargetB : EntSchema("target_b", clientName = "targetBs") { override val id = EntId.int() }
        class BadParent : EntSchema("bad_parents", clientName = "badParents") {
            override val id = EntId.int()
            val a by hasMany<TargetA>()
            val b by hasMany<TargetB>()
        }
        val result = SchemaInspector.validate(listOf(
            BadParent(),
            TargetA(),
            TargetB(),
        ))
        assertIs<SchemaValidationResult.Invalid>(result)
        assertTrue(result.reasons.size >= 2, "expected multiple errors but got: ${result.reasons}")
    }

    @Test
    fun `validate rejects table names PostgreSQL would truncate`() {
        // 64+ bytes: the server would silently truncate this to 63 and
        // the migration differ would never find it under its declared
        // name again.
        class LongTable : EntSchema(
            "this_table_name_is_deliberately_far_too_long_to_survive_the_postgres_identifier_limit",
            clientName = "longTables",
        ) { override val id = EntId.int() }
        val result = SchemaInspector.validate(listOf(LongTable()))
        assertIs<SchemaValidationResult.Invalid>(result)
        assertContains(result.reasons.first(), "truncates")
        assertContains(result.reasons.first(), "table name")
    }

    @Test
    fun `validate rejects column names PostgreSQL would truncate`() {
        class LongColumn : EntSchema("long_columns", clientName = "longColumns") {
            override val id = EntId.int()
            val f by string(
                "this_column_name_is_deliberately_far_too_long_to_survive_the_postgres_identifier_limit",
            )
        }
        val result = SchemaInspector.validate(listOf(LongColumn()))
        assertIs<SchemaValidationResult.Invalid>(result)
        assertContains(result.reasons.first(), "truncates")
        assertContains(result.reasons.first(), "column name")
    }

    @Test
    fun `validate reports an anonymous schema class`() {
        val anonymousSchema = object : EntSchema("things", clientName = "things") {
            override val id = EntId.int()
        }
        val result = SchemaInspector.validate(listOf(anonymousSchema))
        assertIs<SchemaValidationResult.Invalid>(result)
        assertContains(result.reasons.single(), "Anonymous schema classes cannot be generated")
    }

    @Test
    fun `explain rejects invalid schema graph`() {
        // hasMany with no matching belongsTo — validate catches this,
        // and explain should refuse to render rather than showing a
        // misleading "resolved" shape.
        class Orphan : EntSchema("orphans", clientName = "orphans") { override val id = EntId.int() }
        class Parent : EntSchema("parents", clientName = "parents") {
            override val id = EntId.int()
            val orphans by hasMany<Orphan>()
        }
        val err = assertFailsWith<IllegalStateException> {
            SchemaInspector.explain(listOf(
                Parent(),
                Orphan(),
            ))
        }
        assertContains(err.message!!, "Schema validation failed")
        assertContains(err.message!!, "inverse")
    }

    // ── explain: id ─────────────────────────────────────────────────

    @Test
    fun `explain captures id type and strategy`() {
        val graph = SchemaInspector.explain(listOf(InspAuthor(), InspPost()))
        val author = graph.schemas.first { it.entityName == "InspAuthor" }
        assertEquals(FieldType.LONG, author.id.type)
        assertEquals("AUTO_LONG", author.id.strategy)
    }

    @Test
    fun `explain captures UUID id strategy`() {
        val graph = SchemaInspector.explain(listOf(InspProfileUser(), InspProfile()))
        val profile = graph.schemas.first { it.entityName == "InspProfile" }
        assertEquals(FieldType.UUID, profile.id.type)
        assertEquals("CLIENT_UUID", profile.id.strategy)
    }

    // ── explain: fields ─────────────────────────────────────────────

    @Test
    fun `explain lists fields with types and modifiers`() {
        val graph = SchemaInspector.explain(listOf(InspAuthor(), InspPost()))
        val post = graph.schemas.first { it.entityName == "InspPost" }

        assertEquals(2, post.fields.size)
        val title = post.fields[0]
        assertEquals("title", title.name)
        assertEquals(FieldType.STRING, title.type)
        assertFalse(title.nullable)

        val published = post.fields[1]
        assertEquals("published", published.name)
        assertEquals(FieldType.BOOL, published.type)
        assertFalse(published.nullable)
        assertEquals("false", published.default)
    }

    @Test
    fun `explain reports unique fields`() {
        val graph = SchemaInspector.explain(listOf(InspAuthor(), InspPost()))
        val author = graph.schemas.first { it.entityName == "InspAuthor" }
        val email = author.fields.first { it.name == "email" }
        assertTrue(email.unique)
    }

    @Test
    fun `explain reports nullable fields`() {
        val graph = SchemaInspector.explain(listOf(InspProfileUser(), InspProfile()))
        val profile = graph.schemas.first { it.entityName == "InspProfile" }
        val bio = profile.fields.first { it.name == "bio" }
        assertTrue(bio.nullable)
    }

    @Test
    fun `explain uses enum constant name for defaults, not toString`() {
        class Task : EntSchema("tasks", clientName = "tasks") {
            override val id = EntId.int()
            val priority by enum<InspPriority>("priority").default(InspPriority.LOW)
        }
        val graph = SchemaInspector.explain(listOf(Task()))
        val field = graph.schemas[0].fields.first { it.name == "priority" }
        assertEquals("LOW", field.default) // not "low!!"
    }

    @Test
    fun `explain carries edge-driven uniqueness onto reused FK field`() {
        // holder_id field is NOT declared .uniqueIndex(), but the edge adds .uniqueIndex()
        val graph = SchemaInspector.explain(listOf(InspAccountHolder(), InspAccount()))
        val account = graph.schemas.first { it.entityName == "InspAccount" }
        val holderId = account.fields.first { it.name == "holder_id" }
        assertTrue(holderId.unique, "edge .uniqueIndex() should be reflected on the backing field")
    }

    // ── explain: foreign keys ───────────────────────────────────────

    @Test
    fun `explain lists synthesized FK on belongsTo`() {
        val graph = SchemaInspector.explain(listOf(InspAuthor(), InspPost()))
        val post = graph.schemas.first { it.entityName == "InspPost" }

        assertEquals(1, post.foreignKeys.size)
        val fk = post.foreignKeys[0]
        assertEquals("author_id", fk.column)
        assertEquals("authors", fk.targetTable)
        assertEquals("id", fk.targetColumn)
        assertFalse(fk.nullable)
        assertEquals("NO_ACTION", fk.onDelete)
        assertEquals("NO_ACTION", fk.onUpdate)
        assertEquals("fk_posts_author_id", fk.constraintName)
        assertEquals("author", fk.sourceEdge)
    }

    @Test
    fun `explain lists explicit field FK on belongsTo`() {
        val graph = SchemaInspector.explain(listOf(
            InspTag(), InspArticle(), InspArticleTag(),
        ))
        val junction = graph.schemas.first { it.entityName == "InspArticleTag" }

        assertEquals(2, junction.foreignKeys.size)
        val articleFk = junction.foreignKeys.first { it.sourceEdge == "article" }
        assertEquals("article_id", articleFk.column)
        assertEquals("articles", articleFk.targetTable)
        assertFalse(articleFk.nullable)
    }

    @Test
    fun `explain shows onDelete CASCADE`() {
        val graph = SchemaInspector.explain(listOf(InspCascadeParent(), InspCascadeChild()))
        val child = graph.schemas.first { it.entityName == "InspCascadeChild" }
        val fk = child.foreignKeys[0]
        assertEquals("CASCADE", fk.onDelete)
    }

    @Test
    fun `explain shows a declared onUpdate`() {
        class Target : EntSchema("targets", clientName = "targets") { override val id = EntId.int() }
        class Source : EntSchema("sources", clientName = "sources") {
            override val id = EntId.int()
            val target by belongsTo<Target>("target_id").onUpdate(OnUpdate.CASCADE)
        }
        val graph = SchemaInspector.explain(listOf(
            Target(),
            Source(),
        ))
        val source = graph.schemas.first { it.entityName == "Source" }
        val fk = source.foreignKeys[0]
        assertEquals("CASCADE", fk.onUpdate)
        assertContains(SchemaInspector.renderJson(graph), "\"onUpdate\": \"CASCADE\"")
    }

    @Test
    fun `explain shows a declared constraint name`() {
        class Target : EntSchema("targets", clientName = "targets") { override val id = EntId.int() }
        class Source : EntSchema("sources", clientName = "sources") {
            override val id = EntId.int()
            val target by belongsTo<Target>("target_id", constraintName = "fk_source_target")
        }
        val graph = SchemaInspector.explain(listOf(
            Target(),
            Source(),
        ))
        val source = graph.schemas.first { it.entityName == "Source" }
        val fk = source.foreignKeys[0]
        assertEquals("fk_source_target", fk.constraintName)
        assertContains(SchemaInspector.renderJson(graph), "\"constraintName\": \"fk_source_target\"")
    }

    @Test
    fun `validate reports two foreign keys that resolve to one name`() {
        class Target : EntSchema("targets", clientName = "targets") { override val id = EntId.int() }
        // The first edge declares the name the second one gets by default.
        class Source : EntSchema("sources", clientName = "sources") {
            override val id = EntId.int()
            val first by belongsTo<Target>("first_id", constraintName = "fk_sources_second_id")
            val second by belongsTo<Target>("second_id")
        }
        val result = SchemaInspector.validate(listOf(
            Target(),
            Source(),
        ))

        assertIs<SchemaValidationResult.Invalid>(result)
        assertContains(
            result.reasons.single(),
            "Source: Table 'sources' would have 2 constraints named 'fk_sources_second_id': " +
                "the foreign key on first_id and the foreign key on second_id",
        )
    }

    @Test
    fun `validate reports a foreign key named like the primary key`() {
        class Target : EntSchema("targets", clientName = "targets") { override val id = EntId.int() }
        class Source : EntSchema("sources", clientName = "sources") {
            override val id = EntId.int()
            val target by belongsTo<Target>("target_id", constraintName = "sources_pkey")
        }
        val result = SchemaInspector.validate(listOf(
            Target(),
            Source(),
        ))

        assertIs<SchemaValidationResult.Invalid>(result)
        assertContains(
            result.reasons.single(),
            "Table 'sources' would have 2 constraints named 'sources_pkey': " +
                "the primary key and the foreign key on target_id",
        )
    }

    @Test
    fun `explain shows nullable FK for optional belongsTo`() {
        class Target : EntSchema("targets", clientName = "targets") { override val id = EntId.int() }
        class Source : EntSchema("sources", clientName = "sources") {
            override val id = EntId.int()
            val target by belongsTo<Target>("target_id").nullable()
        }
        val graph = SchemaInspector.explain(listOf(
            Target(),
            Source(),
        ))
        val source = graph.schemas.first { it.entityName == "Source" }
        val fk = source.foreignKeys[0]
        assertTrue(fk.nullable)
        assertEquals("SET_NULL", fk.onDelete)
    }

    // ── explain: edges ──────────────────────────────────────────────

    @Test
    fun `explain captures belongsTo edge with FK and inverse`() {
        val graph = SchemaInspector.explain(listOf(InspAuthor(), InspPost()))
        val post = graph.schemas.first { it.entityName == "InspPost" }
        val authorEdge = post.edges.first { it.name == "author" }
        assertEquals("belongsTo", authorEdge.kind)
        assertEquals("InspAuthor", authorEdge.targetSchema)
        assertEquals("author_id", authorEdge.fkColumn)
        assertEquals("posts", authorEdge.inverse)
        assertNull(authorEdge.through)
    }

    @Test
    fun `explain captures hasMany edge with inverse`() {
        val graph = SchemaInspector.explain(listOf(InspAuthor(), InspPost()))
        val author = graph.schemas.first { it.entityName == "InspAuthor" }
        val postsEdge = author.edges.first { it.name == "posts" }
        assertEquals("hasMany", postsEdge.kind)
        assertEquals("InspPost", postsEdge.targetSchema)
        assertNull(postsEdge.fkColumn)
        assertEquals("author", postsEdge.inverse)
    }

    @Test
    fun `explain captures hasOne edge`() {
        val graph = SchemaInspector.explain(listOf(InspProfileUser(), InspProfile()))
        val user = graph.schemas.first { it.entityName == "InspProfileUser" }
        val profileEdge = user.edges.first { it.name == "profile" }
        assertEquals("hasOne", profileEdge.kind)
        assertEquals("InspProfile", profileEdge.targetSchema)
    }

    @Test
    fun `explain captures manyToMany edge with through`() {
        val graph = SchemaInspector.explain(listOf(
            InspTag(), InspArticle(), InspArticleTag(),
        ))
        val tag = graph.schemas.first { it.entityName == "InspTag" }
        val articlesEdge = tag.edges.first { it.name == "articles" }
        assertEquals("manyToMany", articlesEdge.kind)
        assertEquals("InspArticle", articlesEdge.targetSchema)

        val through = articlesEdge.through!!
        assertEquals("article_tags", through.junctionTable)
        assertEquals("tag", through.sourceEdge)
        assertEquals("article", through.targetEdge)
        // throughEntity has no link-table write helpers.
        assertNull(through.writeHelpers)
    }

    @Test
    fun `explain reports the add-remove-set write surface for a writable throughLink side`() {
        val graph = SchemaInspector.explain(listOf(
            InspLinkPost(), InspLinkTag(), InspLinkPostTag(),
        ))
        val post = graph.schemas.first { it.entityName == "InspLinkPost" }
        val tagsEdge = post.edges.first { it.name == "tags" }
        assertEquals(listOf("add", "remove", "set"), tagsEdge.through!!.writeHelpers)
    }

    @Test
    fun `explain reports the write surface for both pair-swapped throughLink sides`() {
        val graph = SchemaInspector.explain(listOf(
            InspLinkPost(), InspLinkTag(), InspLinkPostTag(),
        ))
        val tag = graph.schemas.first { it.entityName == "InspLinkTag" }
        val postsEdge = tag.edges.first { it.name == "posts" }
        assertEquals("manyToMany", postsEdge.kind)
        assertEquals(listOf("add", "remove", "set"), postsEdge.through!!.writeHelpers)
    }

    @Test
    fun `explain does not synthesize reverse manyToMany edges on target schema`() {
        // M2M schema modeling (post-revert): no auto-synthesized reverse edges. The
        // explain output reflects only declared edges.
        val graph = SchemaInspector.explain(listOf(
            InspTag(), InspArticle(), InspArticleTag(),
        ))
        val article = graph.schemas.first { it.entityName == "InspArticle" }
        assertNull(article.edges.firstOrNull { it.name == "tags_articles" })
    }

    // ── explain: indexes ────────────────────────────────────────────

    @Test
    fun `explain lists explicit and synthesized indexes`() {
        val graph = SchemaInspector.explain(listOf(InspAuthor(), InspPost()))
        val author = graph.schemas.first { it.entityName == "InspAuthor" }

        assertEquals(2, author.indexes.size)

        val explicit = author.indexes[0]
        assertEquals("idx_authors_email", explicit.name)
        assertEquals(listOf("email"), explicit.columns)
        assertFalse(explicit.unique)
        assertNull(explicit.where)

        // Synthesized unique index from email.uniqueIndex()
        val synthesized = author.indexes[1]
        assertEquals("idx_authors_email_unique", synthesized.name)
        assertEquals(listOf("email"), synthesized.columns)
        assertTrue(synthesized.unique)
    }

    @Test
    fun `explain includes synthesized unique index for unique edge FK`() {
        val graph = SchemaInspector.explain(listOf(InspProfileUser(), InspProfile()))
        val profile = graph.schemas.first { it.entityName == "InspProfile" }

        val synthIdx = profile.indexes.first { it.name == "idx_profiles_user_id_unique" }
        assertEquals(listOf("user_id"), synthIdx.columns)
        assertTrue(synthIdx.unique)
    }

    @Test
    fun `explain shows partial index with WHERE clause`() {
        val graph = SchemaInspector.explain(listOf(InspEvent()))
        val event = graph.schemas.first { it.entityName == "InspEvent" }

        val partialIdx = event.indexes.first { it.name == "idx_events_deleted_at" }
        assertEquals(listOf("deleted_at"), partialIdx.columns)
        assertEquals("deleted_at IS NULL", partialIdx.where)
    }

    // ── explain: mixins ─────────────────────────────────────────────

    @Test
    fun `explain includes mixin fields`() {
        val graph = SchemaInspector.explain(listOf(InspEvent()))
        val event = graph.schemas.first { it.entityName == "InspEvent" }

        val fieldNames = event.fields.map { it.name }
        assertContains(fieldNames, "created_at")
        assertContains(fieldNames, "updated_at")
        assertContains(fieldNames, "name")
        assertContains(fieldNames, "deleted_at")

        val createdAt = event.fields.first { it.name == "created_at" }
        assertTrue(createdAt.immutable)
        assertEquals("now", createdAt.default)
    }

    @Test
    fun `explain indexes can reference mixin fields`() {
        val graph = SchemaInspector.explain(listOf(InspEvent()))
        val event = graph.schemas.first { it.entityName == "InspEvent" }

        val idx = event.indexes.first { it.name == "idx_events_created_at" }
        assertEquals(listOf("created_at"), idx.columns)
    }

    // ── explain: schema ordering ────────────────────────────────────

    @Test
    fun `explain preserves input order`() {
        val graph = SchemaInspector.explain(listOf(InspPost(), InspAuthor()))
        assertEquals("InspPost", graph.schemas[0].entityName)
        assertEquals("InspAuthor", graph.schemas[1].entityName)
    }

    // ── renderText ──────────────────────────────────────────────────

    @Test
    fun `renderText produces expected format`() {
        val graph = SchemaInspector.explain(listOf(InspAuthor(), InspPost()))
        val text = SchemaInspector.renderText(graph)

        // Header row
        assertContains(text, "Schema: InspAuthor")
        assertContains(text, "Table: authors")
        assertContains(text, "Id: LONG (AUTO_LONG)")

        // Fields table with | delimiters and --- separators
        assertContains(text, "Fields:")
        assertContains(text, "| Name")
        assertContains(text, "| name")
        assertContains(text, "STRING")
        assertContains(text, "NOT NULL")
        assertContains(text, "|---")

        // Edges table
        assertContains(text, "Edges:")
        assertContains(text, "| hasMany")
        assertContains(text, "| InspPost")

        // Foreign Keys table on Post
        assertContains(text, "Schema: InspPost")
        assertContains(text, "Foreign Keys:")
        assertContains(text, "| author_id")
        assertContains(text, "authors.id")
        assertContains(text, "| On Delete | On Update |")
        assertContains(text, "| Constraint")
        assertContains(text, "| fk_posts_author_id")
        assertContains(text, "| NO_ACTION | NO_ACTION |")
        assertContains(text, "| belongsTo")
        assertContains(text, "fk=author_id")

        // Indexes table
        assertContains(text, "Indexes:")
        assertContains(text, "| idx_authors_email")
    }

    @Test
    fun `renderText omits empty sections`() {
        class Bare : EntSchema("bare", clientName = "bares") { override val id = EntId.int() }
        val graph = SchemaInspector.explain(listOf(Bare()))
        val text = SchemaInspector.renderText(graph)

        assertContains(text, "Schema: Bare")
        assertContains(text, "Id: INT (AUTO_INT)")
        assertFalse(text.contains("Fields:"))
        assertFalse(text.contains("Foreign Keys:"))
        assertFalse(text.contains("Edges:"))
        assertFalse(text.contains("Indexes:"))
    }

    @Test
    fun `renderText includes throughLink write helpers on both declared sides`() {
        val graph = SchemaInspector.explain(listOf(
            InspLinkPost(), InspLinkTag(), InspLinkPostTag(),
        ))
        val text = SchemaInspector.renderText(graph)

        assertContains(text, "through=link_post_tags(post, tag), helpers=[add, remove, set]")
        assertContains(text, "through=link_post_tags(tag, post), helpers=[add, remove, set]")
    }

    // ── renderJson ──────────────────────────────────────────────────

    @Test
    fun `renderJson produces valid structure`() {
        val graph = SchemaInspector.explain(listOf(InspAuthor(), InspPost()))
        val json = SchemaInspector.renderJson(graph)

        assertContains(json, "\"schemas\":")
        assertContains(json, "\"entityName\": \"InspAuthor\"")
        assertContains(json, "\"tableName\": \"authors\"")
        assertContains(json, "\"strategy\": \"AUTO_LONG\"")
        assertContains(json, "\"fields\":")
        assertContains(json, "\"name\": \"email\"")
        assertContains(json, "\"unique\": true")
    }

    @Test
    fun `renderJson includes foreign keys and edges`() {
        val graph = SchemaInspector.explain(listOf(InspAuthor(), InspPost()))
        val json = SchemaInspector.renderJson(graph)

        // FK on Post
        assertContains(json, "\"column\": \"author_id\"")
        assertContains(json, "\"targetTable\": \"authors\"")
        assertContains(json, "\"onDelete\": \"NO_ACTION\"")
        assertContains(json, "\"onUpdate\": \"NO_ACTION\"")
        assertContains(json, "\"constraintName\": \"fk_posts_author_id\"")

        // Edge
        assertContains(json, "\"kind\": \"belongsTo\"")
        assertContains(json, "\"fkColumn\": \"author_id\"")
        assertContains(json, "\"inverse\": \"posts\"")
    }

    @Test
    fun `renderJson includes manyToMany through`() {
        val graph = SchemaInspector.explain(listOf(
            InspTag(), InspArticle(), InspArticleTag(),
        ))
        val json = SchemaInspector.renderJson(graph)

        assertContains(json, "\"kind\": \"manyToMany\"")
        assertContains(json, "\"junctionTable\": \"article_tags\"")
        assertContains(json, "\"sourceEdge\": \"tag\"")
        assertContains(json, "\"targetEdge\": \"article\"")
    }

    @Test
    fun `renderJson includes throughLink write helpers`() {
        val graph = SchemaInspector.explain(listOf(
            InspLinkPost(), InspLinkTag(), InspLinkPostTag(),
        ))
        val json = SchemaInspector.renderJson(graph)

        assertContains(json, "\"writeHelpers\": [\"add\", \"remove\", \"set\"]")
    }

    @Test
    fun `renderJson empty schema has empty arrays`() {
        class Bare : EntSchema("bare", clientName = "bares") { override val id = EntId.int() }
        val graph = SchemaInspector.explain(listOf(Bare()))
        val json = SchemaInspector.renderJson(graph)

        assertContains(json, "\"fields\": [")
        assertContains(json, "\"foreignKeys\": [")
        assertContains(json, "\"edges\": [")
        assertContains(json, "\"indexes\": [")
    }

    // ── Filter ─────────────────────────────────────────────────────

    @Test
    fun `filter by schema name`() {
        val graph = SchemaInspector.explain(listOf(InspAuthor(), InspPost()))
        val filtered = SchemaInspector.filter(graph, "InspAuthor")
        assertEquals(1, filtered.schemas.size)
        assertEquals("InspAuthor", filtered.schemas[0].entityName)
    }

    @Test
    fun `filter by table name`() {
        val graph = SchemaInspector.explain(listOf(InspAuthor(), InspPost()))
        val filtered = SchemaInspector.filter(graph, "posts")
        assertEquals(1, filtered.schemas.size)
        assertEquals("InspPost", filtered.schemas[0].entityName)
    }

    @Test
    fun `filter is case-insensitive`() {
        val graph = SchemaInspector.explain(listOf(InspAuthor(), InspPost()))
        val filtered = SchemaInspector.filter(graph, "author")
        assertEquals(1, filtered.schemas.size)
        assertEquals("InspAuthor", filtered.schemas[0].entityName)
    }

    @Test
    fun `filter matches substring`() {
        val graph = SchemaInspector.explain(listOf(InspAuthor(), InspPost()))
        val filtered = SchemaInspector.filter(graph, "ost")
        assertEquals(1, filtered.schemas.size)
        assertEquals("InspPost", filtered.schemas[0].entityName)
    }

    @Test
    fun `filter null or blank returns full graph`() {
        val graph = SchemaInspector.explain(listOf(InspAuthor(), InspPost()))
        assertEquals(2, SchemaInspector.filter(graph, null).schemas.size)
        assertEquals(2, SchemaInspector.filter(graph, "").schemas.size)
        assertEquals(2, SchemaInspector.filter(graph, "  ").schemas.size)
    }

    @Test
    fun `filter no match returns empty graph`() {
        val graph = SchemaInspector.explain(listOf(InspAuthor(), InspPost()))
        val filtered = SchemaInspector.filter(graph, "nonexistent")
        assertTrue(filtered.schemas.isEmpty())
    }

    @Test
    fun `explain distinguishes declaration, client, and storage identities`() {
        // Every name diverges, so any surface that collapsed two of the
        // three identities would show the wrong string here.
        val graph = SchemaInspector.explain(listOf(DivergentUser(), DivergentDoc()))
        val doc = graph.schemas.first { it.entityName == "DivergentDoc" }

        assertEquals("DivergentDoc", doc.entityName)
        assertEquals("stories", doc.clientName)
        assertEquals("legacy_doc_tbl", doc.tableName)

        val title = doc.fields.first { it.apiName == "publicTitle" }
        assertEquals("legacy_title_txt", title.name)

        val edge = doc.edges.first { it.apiName == "writer" }
        assertEquals("writer", edge.name)
        assertEquals("legacy_author_id", edge.fkColumn)

        val fk = doc.foreignKeys.first { it.sourceEdgeApiName == "writer" }
        assertEquals("writer", fk.sourceEdge)
        assertEquals("writerId", fk.propertyName)
        assertEquals("legacy_author_id", fk.column)

        // Both identities reach the rendered output.
        val text = SchemaInspector.renderText(graph)
        assertContains(text, "Client: stories")
        assertContains(text, "publicTitle")
        assertContains(text, "legacy_title_txt")

        val json = SchemaInspector.renderJson(graph)
        assertContains(json, "\"clientName\": \"stories\"")
        assertContains(json, "\"apiName\": \"publicTitle\"")
        assertContains(json, "\"name\": \"legacy_title_txt\"")
    }
}

private class DivergentUser : EntSchema("legacy_user_tbl", clientName = "people") {
    override val id = EntId.long()
    val displayName by string("legacy_name_txt")
}

private class DivergentDoc : EntSchema("legacy_doc_tbl", clientName = "stories") {
    override val id = EntId.long()
    val publicTitle by string("legacy_title_txt")
    val writer by belongsTo<DivergentUser>("legacy_author_id")
}
