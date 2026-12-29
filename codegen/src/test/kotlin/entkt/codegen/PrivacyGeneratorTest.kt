package entkt.codegen

import com.squareup.kotlinpoet.ClassName
import com.squareup.kotlinpoet.FileSpec
import com.squareup.kotlinpoet.KModifier
import com.squareup.kotlinpoet.ParameterizedTypeName.Companion.parameterizedBy
import com.squareup.kotlinpoet.TypeAliasSpec
import com.squareup.kotlinpoet.TypeSpec
import entkt.codegen.entity.EntityGenerator
import entkt.codegen.fixtures.Car
import entkt.codegen.fixtures.User
import entkt.codegen.metadata.EntityGenerationSpec
import entkt.codegen.mutation.EdgeChangesViewGenerator
import entkt.codegen.mutation.PendingEdgeOpsGenerator
import entkt.codegen.mutation.PolicyScopeGenerator
import entkt.codegen.mutation.PrivacyScopeGenerator
import entkt.codegen.mutation.UpdatePatchGenerator
import entkt.codegen.mutation.WriteCandidateGenerator
import entkt.runtime.driver.JsonMapperIds
import entkt.runtime.mutation.FieldPatch
import entkt.schema.EntId
import entkt.schema.EntSchema
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PrivacyGeneratorTest {

    private val writeCandidateGenerator = WriteCandidateGenerator("com.example.ent")
    private val updatePatchGenerator = UpdatePatchGenerator("com.example.ent")
    private val pendingEdgeOpsGenerator = PendingEdgeOpsGenerator("com.example.ent")
    private val edgeChangesViewGenerator = EdgeChangesViewGenerator("com.example.ent")
    private val privacyScopeGenerator = PrivacyScopeGenerator("com.example.ent", TEST_VIEWER)
    private val policyScopeGenerator = PolicyScopeGenerator("com.example.ent", TEST_VIEWER)

    /** One file from each of the six generators this class tests. */
    private fun generateFileSpecs(entitySpec: EntityGenerationSpec): List<FileSpec> = listOf(
        writeCandidateGenerator.generateFileSpec(entitySpec),
        updatePatchGenerator.generateFileSpec(entitySpec),
        pendingEdgeOpsGenerator.generateFileSpec(entitySpec),
        edgeChangesViewGenerator.generateFileSpec(entitySpec),
        privacyScopeGenerator.generateFileSpec(entitySpec),
        policyScopeGenerator.generateFileSpec(entitySpec),
    )

    @Test
    fun `generates no type aliases for rules`() {
        val user = User()
        EntSchema.resolveEdges(listOf(user, Car()))
        val members = generateFileSpecs(EntityGenerationSpec.from(user)).flatMap { file -> file.members }

        assertEquals(emptyList(), members.filterIsInstance<TypeAliasSpec>().map { it.name })
    }

    @Test
    fun `LOAD rules use the entity directly without a generated wrapper`() {
        val user = User()
        EntSchema.resolveEdges(listOf(user, Car()))
        val output = generateFileSpecs(EntityGenerationSpec.from(user)).joinToString("\n") { file -> file.toString() }

        assertFalse(
            output.contains("LoadPrivacyItem"),
            "LOAD rules should not require a generated wrapper\n$output",
        )
        assertFalse(
            output.contains("val client: EntClient"),
            "Privacy artifacts should not carry hook-only client state\n$output",
        )
    }

    @Test
    fun `generates WriteCandidate with all schema fields except id`() {
        val user = User()
        EntSchema.resolveEdges(listOf(user, Car()))
        val output = writeCandidateGenerator.generateFileSpec(EntityGenerationSpec.from(user)).toString()

        assertContains(output, "data class UserWriteCandidate")
        assertContains(output, ": WriteCandidate<User>")
        assertContains(output, "val name: String")
        assertContains(output, "val email: String")
        assertContains(output, "val age: Int?")
        assertFalse(
            output.contains("val id:"),
            "WriteCandidate should not have id\n$output",
        )
    }

    @Test
    fun `redacting an immutable field preserves array display and leaves the patch formatter alone`() {
        class Credential : EntSchema("credentials", clientName = "credentials") {
            override val id = EntId.long()
            val token by string("token").sensitive().immutable()
            val bytes by json<ByteArray>("bytes").nullable()
        }
        val schema = Credential()
        EntSchema.resolveEdges(listOf(schema))
        val entitySpec = EntityGenerationSpec.from(schema)
        val files = listOf(
            writeCandidateGenerator.generateFileSpec(entitySpec),
            updatePatchGenerator.generateFileSpec(entitySpec),
        )
        val types = files.flatMap { file -> file.members }
            .filterIsInstance<TypeSpec>()
            .associateBy { it.name }

        val candidate = types.getValue("CredentialWriteCandidate").funSpecs.single { it.name == "toString" }
        assertContains(candidate.body.toString(), "token=<redacted by EntKt>")
        assertContains(candidate.body.toString(), "bytes=\${bytes.contentToString()}")
        assertFalse(types.getValue("CredentialUpdatePatch").funSpecs.any { it.name == "toString" })
    }

    @Test
    fun `a sensitive FieldPatch stored as JSON only exposes the outer update assignment`() {
        class AuditEntry : EntSchema("audit_entries", clientName = "auditEntries") {
            override val id = EntId.long()
            val change by json<FieldPatch<String>>("change").nullable().sensitive()
        }
        val schema = AuditEntry()
        EntSchema.resolveEdges(listOf(schema))
        val entity = EntityGenerator("com.example.ent", jsonMapper = JsonMapperIds.JACKSON)
            .generateFileSpec(EntityGenerationSpec.from(schema))
        val writeCandidate = writeCandidateGenerator.generateFileSpec(EntityGenerationSpec.from(schema)).toString()
        val updatePatch = updatePatchGenerator.generateFileSpec(EntityGenerationSpec.from(schema)).toString()

        assertContains(entity.toString(), "change=<redacted by EntKt>")
        assertContains(writeCandidate, "change=<redacted by EntKt>")
        assertContains(updatePatch, "change=\${change.toRedactedString()}")
    }

    @Test
    fun `no per-entity privacy config type is generated`() {
        val user = User()
        EntSchema.resolveEdges(listOf(user, Car()))
        val members = generateFileSpecs(EntityGenerationSpec.from(user)).flatMap { file -> file.members }

        val declaredNames = members.filterIsInstance<TypeSpec>().map { it.name } +
            members.filterIsInstance<TypeAliasSpec>().map { it.name }
        assertFalse("UserPrivacyConfig" in declaredNames, declaredNames.toString())
    }

    @Test
    fun `privacy scope only binds the viewer, the client and lifecycle items and passes config to the runtime base`() {
        val user = User()
        EntSchema.resolveEdges(listOf(user, Car()))
        val scope = privacyScopeGenerator.generateFileSpec(EntityGenerationSpec.from(user)).members
            .filterIsInstance<TypeSpec>()
            .single { it.name == "UserPrivacyScope" }

        assertEquals(
            ClassName("entkt.runtime.privacy", "EntityPrivacyScope").parameterizedBy(
                TEST_VIEWER,
                ClassName("com.example.ent", "ReadOnlyEntClient"),
                ClassName("com.example.ent", "User"),
                ClassName("com.example.ent", "UserWriteCandidate"),
                ClassName("com.example.ent", "UserUpdateRuleInput"),
                ClassName("com.example.ent", "UserDeleteRuleInput"),
            ),
            scope.superclass,
        )
        val constructor = requireNotNull(scope.primaryConstructor)
        assertEquals(setOf(KModifier.INTERNAL), constructor.modifiers)
        assertEquals("config", constructor.parameters.single().name)
        assertEquals(
            ClassName("entkt.runtime.privacy", "EntityPrivacyConfig").parameterizedBy(
                TEST_VIEWER,
                ClassName("com.example.ent", "ReadOnlyEntClient"),
                ClassName("com.example.ent", "User"),
                ClassName("com.example.ent", "UserWriteCandidate"),
                ClassName("com.example.ent", "UserUpdateRuleInput"),
                ClassName("com.example.ent", "UserDeleteRuleInput"),
            ),
            constructor.parameters.single().type,
        )
        assertEquals(listOf("config"), scope.superclassConstructorParameters.map { it.toString() })
        assertTrue(scope.propertySpecs.isEmpty(), "The config is stored only by the runtime base")
        assertTrue(scope.funSpecs.isEmpty(), "All registration forms belong in runtime")
    }

    @Test
    fun `id-only schema emits constructible WriteCandidate class`() {
        class Empty : EntSchema("empties", clientName = "empties") {
            override val id = EntId.int()
        }
        val idOnly = Empty()
        EntSchema.resolveEdges(listOf(idOnly))
        val output = writeCandidateGenerator.generateFileSpec(EntityGenerationSpec.from(idOnly)).toString()

        assertContains(output, "class EmptyWriteCandidate")
        assertContains(output, ": WriteCandidate<Empty>")
        assertFalse(
            output.contains("data class EmptyWriteCandidate"),
            "Should not be a data class (no properties)\n$output",
        )
        assertFalse(
            output.contains("object EmptyWriteCandidate"),
            "Should not be an object (must be constructible with parens)\n$output",
        )
    }

    @Test
    fun `generates PolicyScope with privacy block`() {
        val user = User()
        EntSchema.resolveEdges(listOf(user, Car()))
        val output = policyScopeGenerator.generateFileSpec(EntityGenerationSpec.from(user)).toString()

        assertContains(output, "class UserPolicyScope")
        assertContains(output, "fun privacy(block: UserPrivacyScope.() -> Unit)")
    }

    @Test
    fun `generates PolicyScope with validation block`() {
        val user = User()
        EntSchema.resolveEdges(listOf(user, Car()))
        val output = policyScopeGenerator.generateFileSpec(EntityGenerationSpec.from(user)).toString()

        assertContains(output, "fun validation(block: UserValidationScope.() -> Unit)")
    }

    @Test
    fun `PolicyScope constructor takes both privacy and validation config`() {
        val user = User()
        EntSchema.resolveEdges(listOf(user, Car()))
        val output = policyScopeGenerator.generateFileSpec(EntityGenerationSpec.from(user)).toString()
            .replace("\\s+".toRegex(), " ")

        assertContains(
            output,
            "privacyConfig: EntityPrivacyConfig<AppViewer, ReadOnlyEntClient, User, UserWriteCandidate, " +
                "UserUpdateRuleInput, UserDeleteRuleInput>",
        )
        assertContains(
            output,
            "validationConfig: EntityValidationConfig<ReadOnlyEntClient, UserWriteCandidate, " +
                "UserUpdateRuleInput, UserDeleteRuleInput>",
        )
    }

    // ---------- link-table M2M helpers PendingEdgeOps aggregator on UpdateHookContext ----------

    @Test
    fun `emits empty PendingEdgeOps aggregator for schemas without link-table edges`() {
        val user = User()
        EntSchema.resolveEdges(listOf(user, Car()))
        val output = pendingEdgeOpsGenerator.generateFileSpec(EntityGenerationSpec.from(user)).toString()
            .replace("\\s+".toRegex(), " ")

        // Aggregator type exists so the hook context has uniform shape.
        // It's a plain class (not data) because Kotlin rejects zero-param
        // data classes. The no-arg constructor lets the hook context
        // default-construct it.
        assertContains(output, "public class UserPendingEdgeOps()")
        assertContains(output, ": UpdatePendingEdges<User>")
        assertFalse(
            output.contains("public data class UserPendingEdgeOps"),
            "Empty aggregator must not be a data class\n$output",
        )
    }

    @Test
    fun `emits typed PendingEdgeOps aggregator with one field per link-table edge`() {
        val output = pendingEdgeOpsGenerator.generateFileSpec(makeLinkM2MEntitySpec()).toString()
            .replace("\\s+".toRegex(), " ")

        // Data class with typed `tags: PendingEdgeOps<UUID>` field
        // defaulting to empty (so callers can construct without args).
        assertContains(output, "public data class PrivM2MPostPendingEdgeOps")
        assertContains(output, ": UpdatePendingEdges<PrivM2MPost>")
        assertContains(output, "public val tags: PendingEdgeOps<UUID>")
        assertContains(output, "PendingEdgeOps()")
    }

    @Test
    fun `beforeUpdate state gains a pendingEdges field`() {
        val user = User()
        EntSchema.resolveEdges(listOf(user, Car()))
        val output = generateHookStateFileSpecs(EntityGenerationSpec.from(user))
            .single { it.name == "UserBeforeUpdateState" }.toString()
            .replace("\\s+".toRegex(), " ")

        assertContains(output, "pendingEdges: UserPendingEdgeOps")
        assertContains(output, "public val pendingEdges: UserPendingEdgeOps")
        assertContains(output, ": BeforeUpdateHookState<User>")
    }

    @Test
    fun `beforeSave state implements its lifecycle marker`() {
        val user = User()
        EntSchema.resolveEdges(listOf(user, Car()))
        val output = generateHookStateFileSpecs(EntityGenerationSpec.from(user))
            .single { it.name == "UserBeforeSaveState" }.toString()

        assertContains(output, ": BeforeSaveHookState<User>")
    }

    @Test
    fun `beforeUpdate state for entity with M2M edge is typed against per-entity aggregator`() {
        val output = makeLinkM2MHookStateOutput()

        // The pendingEdges field is typed to the per-entity aggregator,
        // not the generic PendingEdgeOps<ID>.
        assertContains(output, "pendingEdges: PrivM2MPostPendingEdgeOps")
    }

    // ---------- link-table M2M helpers EdgeChangesView sidecar ----------

    @Test
    fun `emits empty EdgeChangesView for schemas without link-table edges`() {
        val user = User()
        EntSchema.resolveEdges(listOf(user, Car()))
        val output = edgeChangesViewGenerator.generateFileSpec(EntityGenerationSpec.from(user)).toString()
            .replace("\\s+".toRegex(), " ")

        // Uniform-shape pattern: plain class with a no-arg constructor
        // when there are no fields, so the privacy/validation context
        // can default-construct it.
        assertContains(output, "public class UserEdgeChangesView()")
        assertFalse(
            output.contains("public data class UserEdgeChangesView"),
            "Empty EdgeChangesView must not be a data class\n$output",
        )
    }

    @Test
    fun `emits typed EdgeChangesView with one EdgeChanges field per link-table edge`() {
        val output = edgeChangesViewGenerator.generateFileSpec(makeLinkM2MEntitySpec()).toString()
            .replace("\\s+".toRegex(), " ")

        // Data class with typed `tags: EdgeChanges<UUID>` defaulting to
        // empty.
        assertContains(output, "public data class PrivM2MPostEdgeChangesView")
        assertContains(output, "public val tags: EdgeChanges<UUID>")
        assertContains(output, "EdgeChanges()")
    }
}

// ---------- link-table M2M helpers test schemas (PrivacyGeneratorTest) ----------

private class PrivM2MPost : EntSchema("m2m_priv_posts", clientName = "privM2MPosts") {
    override val id = EntId.long()
    val title by string("title")
    val tags by manyToMany<PrivM2MTag>()
        .throughLink<PrivM2MPostTagJunction>(PrivM2MPostTagJunction::post, PrivM2MPostTagJunction::tag)
}
private class PrivM2MTag : EntSchema("m2m_priv_tags", clientName = "privM2MTags") {
    override val id = EntId.uuid()
    val name by string("name")
}
private class PrivM2MPostTagJunction : EntSchema("m2m_priv_post_tags", clientName = "privM2MPostTagJunctions") {
    override val id = EntId.long()
    val post by belongsTo<PrivM2MPost>("post_id").onDelete(entkt.schema.OnDelete.CASCADE)
    val tag by belongsTo<PrivM2MTag>("tag_id").onDelete(entkt.schema.OnDelete.CASCADE)
    val pair = index("idx_m2m_priv_post_tags_pair", post.fk, tag.fk).unique()
}

private fun makeLinkM2MEntitySpec(): EntityGenerationSpec {
    val post = PrivM2MPost()
    val tag = PrivM2MTag()
    val postTag = PrivM2MPostTagJunction()
    EntSchema.resolveEdges(listOf(post, tag, postTag))

    return EntityGenerationSpec.from(post)
}

private fun makeLinkM2MHookStateOutput(): String {
    val post = PrivM2MPost()
    val tag = PrivM2MTag()
    val postTag = PrivM2MPostTagJunction()
    EntSchema.resolveEdges(listOf(post, tag, postTag))
    return generateHookStateFileSpecs(EntityGenerationSpec.from(post))
        .single { it.name == "PrivM2MPostBeforeUpdateState" }
        .toString()
        .replace("\\s+".toRegex(), " ")
}
