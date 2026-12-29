package entkt.codegen

import entkt.codegen.fixtures.Car
import entkt.codegen.fixtures.User
import entkt.codegen.validation.SchemaValidationResult
import entkt.codegen.validation.SchemaValidator
import entkt.schema.EdgeKind
import entkt.schema.EntId
import entkt.schema.EntSchema
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertSame
import kotlin.test.assertTrue

// M2M test schemas for resolving a junction against the validated schemas
private class M2mGroupSchema : EntSchema("groups", clientName = "m2mGroupSchemas") {
    override val id = EntId.int()
    val name by string("name")
    val members by manyToMany<M2mPersonSchema>()
        .throughEntity<M2mMembershipSchema>(M2mMembershipSchema::group, M2mMembershipSchema::person)
}

private class M2mPersonSchema : EntSchema("persons", clientName = "m2mPersonSchemas") {
    override val id = EntId.int()
    val name by string("name")
}

private class M2mMembershipSchema : EntSchema("memberships", clientName = "m2mMembershipSchemas") {
    override val id = EntId.int()
    val groupId by int("group_id")
    val personId by int("person_id")
    val group by belongsTo<M2mGroupSchema>("group_id").field(groupId)
    val person by belongsTo<M2mPersonSchema>("person_id").field(personId)
}

// Derived-name collision fixtures. Entity names come from the class, so
// each class is literally named after the collision it provokes:
// `Account` + `AccountCreateDraft` collide on the generated AccountCreateDraft.kt
// file, `Account` + `AccountDescriptor` collide on the generated descriptor,
// and `Post` + `PostValidationScope` collide on a top-level class declared inside PostValidation.kt.
private class Account : EntSchema("artifact_bases", clientName = "accounts") {
    override val id = EntId.int()
    val name by string("name").uniqueIndex()
}

private class AccountCreateDraft : EntSchema("artifact_suffixed", clientName = "accountCreateDrafts") {
    override val id = EntId.int()
    val note by string("note")
}

private class AccountDescriptor : EntSchema("artifact_descriptors", clientName = "accountDescriptors") {
    override val id = EntId.int()
    val note by string("note")
}

private class AccountReadQuery : EntSchema("artifact_read_queries", clientName = "accountReadQueries") {
    override val id = EntId.int()
}

private class AccountReadIndexes : EntSchema("artifact_read_indexes", clientName = "accountReadIndexes") {
    override val id = EntId.int()
}

private class Post : EntSchema("collide_posts", clientName = "collidePosts") {
    override val id = EntId.int()
    val name by string("name")
}

private class PostValidationScope : EntSchema("collide_scopes", clientName = "collideScopes") {
    override val id = EntId.int()
    val note by string("note")
}

// Named after a type the generated client declares.
private class EntClientScope : EntSchema("reserved_scope", clientName = "reservedScopes") {
    override val id = EntId.int()
    val label by string("label")
}

class EntGeneratorTest {

    private val generator = EntGenerator("com.example.ent", TEST_VIEWER_TYPE)

    @Test
    fun `generates schema and client classes in separate files`() {
        val car = Car()
        val user = User()
        EntSchema.resolveEdges(listOf(car, user))
        val schemas = listOf(
            car,
            user,
        )
        val files = generator.generateFileSpecs(schemas)

        // Per schema: entity, descriptor, one descriptor per edge, three
        // hook-state files, create draft, create/delete callbacks, update draft, update callbacks, full/read
        // queries, query scope, repo, read surface, read repo, write candidate, update patch, pending edge ops,
        // edge changes view, privacy scope, policy scope, validation,
        // and same-named compound rule-input files for UPDATE and DELETE.
        // The schema-set-level files are EntReadRuntime, ReadOnlyEntClient, ReadOnlyEntClientImpl, and the
        // public client DSL/facades.
        // User additionally gets full/read index-helper files; Car has no eligible
        // indexes and therefore has no corresponding file.
        assertEquals(24 * schemas.size + 11 + 2 + 4, files.size)
        val names = files.map { it.name }.toSet()
        assertEquals(
            setOf(
                "Car", "CarDescriptor", "CarUserEdgeDescriptor",
                "CarBeforeSaveState", "CarBeforeCreateState", "CarBeforeUpdateState",
                "CarCreateDraft", "CarUpdateDraft", "CarQuery", "CarReadQuery", "CarQueryScope", "CarRepo",
                "CarWriteCandidate", "CarUpdatePatch", "CarPendingEdgeOps", "CarEdgeChangesView",
                "CarPrivacyScope", "CarPolicyScope", "CarValidation",
                "CarCreateCallbacks", "CarDeleteCallbacks", "CarUpdateCallbacks",
                "CarUpdateRuleInput", "CarDeleteRuleInput", "CarReadSurface", "CarReadRepo",
                "User", "UserDescriptor", "UserCarsEdgeDescriptor",
                "UserBeforeSaveState", "UserBeforeCreateState", "UserBeforeUpdateState",
                "UserCreateDraft", "UserUpdateDraft", "UserQuery", "UserReadQuery", "UserQueryScope", "UserRepo",
                "UserWriteCandidate", "UserUpdatePatch", "UserPendingEdgeOps", "UserEdgeChangesView",
                "UserPrivacyScope", "UserPolicyScope", "UserValidation",
                "UserCreateCallbacks", "UserDeleteCallbacks", "UserUpdateCallbacks",
                "UserUpdateRuleInput", "UserDeleteRuleInput", "UserReadSurface", "UserReadRepo",
                "UserIndexes", "UserReadIndexes",
                "EntReadRuntime",
                "ReadOnlyEntClient",
                "ReadOnlyEntClientImpl",
                "EntClientHooks",
                "EntClientPolicies",
                "EntClientInterceptors",
                "EntClientConfig",
                "EntClientScope",
                "_EntHookClientScope",
                "EntTransactionClient",
                "EntClient",
            ),
            names,
        )
    }

    @Test
    fun `generated files only document required creation when schemas have no comments`() {
        val car = Car()
        val user = User()
        EntSchema.resolveEdges(listOf(car, user))
        val commentStart = Regex("(?m)^\\s*(?://|/\\*)")

        val commentedFiles = generator.generateFileSpecs(listOf(car, user))
            .filter { commentStart.containsMatchIn(it.toString()) }
            .map { it.name }

        assertEquals(
            setOf("CarRepo", "UserRepo"),
            commentedFiles.toSet(),
            "Only required-parameter creation should add generated documentation",
        )
    }

    @Test
    fun `schema name colliding with a derived artifact name is rejected`() {
        val base = Account()
        val suffixed = AccountCreateDraft()
        EntSchema.resolveEdges(listOf(base, suffixed))
        val error = assertFailsWith<IllegalStateException> {
            generator.generateFileSpecs(
                listOf(
                    base,
                    suffixed,
                ),
            )
        }
        assertContains(error.message!!, "AccountCreateDraft.kt")
    }

    @Test
    fun `schema name colliding with an entity descriptor is rejected`() {
        val base = Account()
        val descriptorNamedEntity = AccountDescriptor()
        EntSchema.resolveEdges(listOf(base, descriptorNamedEntity))

        val error = assertFailsWith<IllegalStateException> {
            generator.generateFileSpecs(
                listOf(
                    base,
                    descriptorNamedEntity,
                ),
            )
        }

        assertContains(error.message!!, "AccountDescriptor.kt")
    }

    @Test
    fun `schema names colliding with read-only query artifacts are rejected`() {
        for (suffixed in listOf(AccountReadQuery(), AccountReadIndexes())) {
            val base = Account()
            EntSchema.resolveEdges(listOf(base, suffixed))

            val error = assertFailsWith<IllegalStateException> {
                generator.generateFileSpecs(listOf(base, suffixed))
            }

            assertContains(error.message!!, "${suffixed::class.simpleName}.kt")
        }
    }

    @Test
    fun `schema name colliding with a generated validation scope is rejected`() {
        val post = Post()
        val scopeNamedEntity = PostValidationScope()
        EntSchema.resolveEdges(listOf(post, scopeNamedEntity))

        val error = assertFailsWith<IllegalStateException> {
            generator.generateFileSpecs(
                listOf(
                    post,
                    scopeNamedEntity,
                ),
            )
        }

        assertContains(error.message!!, "Generated top-level type collisions")
        assertContains(error.message!!, "'PostValidationScope'")
        assertContains(error.message!!, "PostValidation.kt")
        assertContains(error.message!!, "PostValidationScope.kt")
    }

    @Test
    fun `the inspector and the generator agree on clientName errors`() {
        // The inspector must never report a schema as valid that
        // generation then rejects. Asserting agreement — rather than
        // asserting each side separately — is what keeps a future check
        // from being added to one entry point only.
        for (inputs in listOf(
            listOf(DupClientA(), DupClientB()),
            listOf(ReservedClientName()),
        )) {
            inputs.forEach { EntSchema.resolveEdges(listOf(it)) }
            val inspectorResult = assertIs<SchemaValidationResult.Invalid>(SchemaInspector.validate(inputs))
            val inspectorErrors = inspectorResult.reasons
            val generatorError = assertFailsWith<IllegalStateException> {
                EntGenerator("com.example.ent", TEST_VIEWER_TYPE).generateFileSpecs(inputs)
            }.message!!

            assertTrue(
                inspectorErrors.isNotEmpty(),
                "inspector reported valid but generation failed with: $generatorError",
            )
            // Same diagnostic text on both paths.
            assertTrue(
                inspectorErrors.any { it in generatorError },
                "inspector and generator disagree.\ninspector: $inspectorErrors\ngenerator: $generatorError",
            )
        }
    }

    @Test
    fun `generateFileSpecs rejects a table name that validate rejects`() {
        class LongTable : EntSchema(
            "this_table_name_is_deliberately_far_too_long_to_survive_the_postgres_identifier_limit",
            clientName = "longTables",
        ) { override val id = EntId.int() }

        val error = assertFailsWith<IllegalStateException> {
            generator.generateFileSpecs(listOf(LongTable()))
        }

        assertContains(error.message!!, "truncates")
    }

    @Test
    fun `generateFileSpecs lists every validation error in one message`() {
        val error = assertFailsWith<IllegalStateException> {
            generator.generateFileSpecs(listOf(DupClientA(), DupClientB(), EntClientScope()))
        }

        assertContains(error.message!!, "Schema validation failed")
        assertContains(error.message!!, "all declare clientName = 'records'")
        assertContains(error.message!!, "reserved generated client capability type")
    }

    @Test
    fun `viewerType must be the fully qualified name of a top-level class`() {
        val invalidViewerTypes = listOf(
            "",
            "AppViewer",
            "com.example.auth.",
            "com..AppViewer",
            "com.example.auth.App Viewer",
            "com.example.auth.AppViewer<String>",
            "com.example.auth.AppViewer?",
        )

        for (viewerType in invalidViewerTypes) {
            val failure = assertFailsWith<IllegalArgumentException>("viewerType \"$viewerType\"") {
                EntGenerator("com.example.ent", viewerType)
            }

            val message = failure.message.orEmpty()
            assertContains(message, "viewerType must be the fully qualified name")
            assertContains(message, "but was \"$viewerType\"")
        }
    }

    @Test
    fun `viewerType cannot be named after a Kotlin declaration that generated sources reference by name`() {
        for (simpleName in listOf("String", "Any", "Unit", "Map")) {
            val viewerType = "com.example.auth.$simpleName"

            val failure = assertFailsWith<IllegalArgumentException>(viewerType) {
                EntGenerator("com.example.ent", viewerType)
            }

            val message = failure.message.orEmpty()
            assertContains(message, "viewerType \"$viewerType\" is named after the Kotlin declaration '$simpleName'")
            assertContains(message, "Rename the viewer type")
        }
    }

    @Test
    fun `the command line entry point names viewerType when that argument is missing`() {
        val failure = assertFailsWith<IllegalArgumentException> {
            main(arrayOf("com.example.ent", "build/unused-output"))
        }

        assertContains(failure.message.orEmpty(), "viewerType is required")
    }

    @Test
    fun `generated code is bound to the configured viewer type`() {
        val car = Car()
        val user = User()
        EntSchema.resolveEdges(listOf(car, user))

        val files = EntGenerator("com.example.ent", "com.acme.identity.Principal")
            .generateFileSpecs(listOf(car, user))
        val sources = files.associate { file -> file.name to file.toString() }

        val repository = sources.getValue("UserRepo")
        assertContains(repository, "import com.acme.identity.Principal")
        assertContains(repository, "GeneratedIdRepository<Principal, User,")
        assertContains(
            sources.getValue("UserPrivacyScope"),
            "EntityPrivacyScope<Principal, ReadOnlyEntClient, User,",
        )
        assertContains(sources.getValue("UserBeforeCreateState"), "viewerContext: ViewerContext<Principal>")
        for ((name, source) in sources) {
            assertFalse("entkt.runtime.privacy.Viewer\n" in source, "$name still names the removed runtime Viewer")
        }
    }

    @Test
    fun `all generated files have correct package`() {
        val car = Car()
        val user = User()
        EntSchema.resolveEdges(listOf(car, user))
        val schemas = listOf(
            car,
            user,
        )
        val files = generator.generateFileSpecs(schemas)

        files.forEach { file ->
            assertEquals("com.example.ent", file.packageName)
        }
    }

    @Test
    fun `validation resolves edges against the schemas it is given`() {
        val group = M2mGroupSchema()
        val person = M2mPersonSchema()
        SchemaValidator.validateOrThrow(listOf(group, person, M2mMembershipSchema()))

        // The same group and person are validated again with another junction instance.
        val laterMembership = M2mMembershipSchema()
        SchemaValidator.validateOrThrow(listOf(group, person, laterMembership))

        val members = group.edges().single()
        assertSame(laterMembership, (members.kind as EdgeKind.ManyToMany).through.junction)
    }
}

// `driver` is a fixed member of the generated client.
private class ReservedClientName : EntSchema("reserved_client", clientName = "driver") {
    override val id = EntId.int()
    val label by string("label")
}

// Two schemas claiming the same client property.
private class DupClientA : EntSchema("dup_client_a", clientName = "records") {
    override val id = EntId.int()
    val label by string("label")
}

private class DupClientB : EntSchema("dup_client_b", clientName = "records") {
    override val id = EntId.int()
    val label by string("label")
}
