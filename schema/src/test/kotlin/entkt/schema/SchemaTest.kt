package entkt.schema

import kotlin.reflect.KClass
import kotlin.reflect.full.declaredFunctions
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

// Example enums

enum class Role { ADMIN, USER, MODERATOR }

enum class TaskStatus { TODO, IN_PROGRESS, DONE }

// Example schemas using the typed-handles API

class Car : EntSchema("cars", clientName = "cars") {
    override val id = EntId.int()
    val model by string("model")
    val year by int("year")
    val price by float("price").nullable()
}

class User : EntSchema("users", clientName = "users") {
    override val id = EntId.int()
    val name by string("name")
    val age by int("age").nullable()
    val email by string("email").uniqueIndex()
    val role by enum<Role>("role").default(Role.USER)
    val active by bool("active").default(true)
    val createdAt by instant("created_at").immutable()

    val cars by hasMany<Car>()

    val byNameEmail = index("idx_name_email", name, email).unique()
    val byCreatedAt = index("idx_created_at", createdAt)
    val byEmailPartial = index("idx_email_partial", email).unique().where("active = true")
}

class Group : EntSchema("groups", clientName = "groups") {
    override val id = EntId.int()
    val name by string("name")

    val users by manyToMany<User>()
        .throughEntity<UserGroup>(UserGroup::group, UserGroup::user)
}

class UserGroup : EntSchema("user_groups", clientName = "userGroups") {
    override val id = EntId.int()
    val joinedAt by instant("joined_at")

    val userId by int("user_id")
    val groupId by int("group_id")

    val user by belongsTo<User>("user_id").field(userId)
    val group by belongsTo<Group>("group_id").field(groupId)
}

class Task : EntSchema("tasks", clientName = "tasks") {
    override val id = EntId.int()
    val title by string("title")
    val status by enum<TaskStatus>("status").default(TaskStatus.TODO)
}

class Company : EntSchema("companies", clientName = "companies") {
    override val id = EntId.int()

    val timestamps = include(::Timestamps)
    val softDelete = include { scope -> SoftDelete(scope, "idx_deleted_at") }

    val name by string("name").uniqueIndex()

    val employees by hasMany<User>()
}

class Timestamps(scope: EntMixin.Scope) : EntMixin(scope) {
    val createdAt by instant("created_at").defaultNow().immutable()
    val updatedAt by instant("updated_at").defaultNow().updateDefaultNow()
}

class SoftDelete(
    scope: EntMixin.Scope,
    private val indexName: String,
) : EntMixin(scope) {
    val deletedAt by instant("deleted_at").nullable()
    val byDeletedAt = index(indexName, deletedAt)
}

class PostWithMixins : EntSchema("posts", clientName = "postWithMixinses") {
    override val id = EntId.long()

    val timestamps = include(::Timestamps)
    val softDelete = include { scope -> SoftDelete(scope, "idx_posts_deleted_at") }

    val title by string("title")
    val byCreatedAt = index("idx_posts_created_at", timestamps.createdAt)
}

class NoteWithInitMixin : EntSchema("notes", clientName = "noteWithInitMixins") {
    override val id = EntId.long()

    init {
        include(::Timestamps)
    }

    val body by string("body")
}

// Schemas for computed-getter detection tests (must be file-level for forward references)

private class ComputedGetterTarget : EntSchema("targets", clientName = "computedGetterTargets") {
    override val id = EntId.int()
    val items get() = hasMany<ComputedGetterSource>()
}

private class ComputedGetterSource : EntSchema("sources", clientName = "computedGetterSources") {
    override val id = EntId.int()
    val target by belongsTo<ComputedGetterTarget>("target_id").inverse(ComputedGetterTarget::items)
}

private class M2mSide : EntSchema("sides", clientName = "m2mSides") {
    override val id = EntId.int()
}

private class ComputedGetterJunction : EntSchema("junctions", clientName = "computedGetterJunctions") {
    override val id = EntId.int()
    val left get() = belongsTo<M2mSide>("left_id")
    val right by belongsTo<M2mSide>("right_id")
}

private class ComputedGetterOwner : EntSchema("owners", clientName = "computedGetterOwners") {
    override val id = EntId.int()
    val sides by manyToMany<M2mSide>()
        .throughEntity<ComputedGetterJunction>(ComputedGetterJunction::left, ComputedGetterJunction::right)
}

// Fixtures for ref-resolution validation in ManyToManyBuilder.resolve().
private class M2mTargetA : EntSchema("a", clientName = "m2mTargetAs") {
    override val id = EntId.int()
}
private class M2mTargetB : EntSchema("b", clientName = "m2mTargetBs") {
    override val id = EntId.int()
}

// Junction whose two belongsTo edges both point at M2mTargetA.
// Using either as sourceEdge from a non-A declaring schema triggers
// the "not the declaring schema" check.
private class BadSourceJunction : EntSchema("bad_source_junction", clientName = "badSourceJunctions") {
    override val id = EntId.int()
    val first by belongsTo<M2mTargetA>("first_id")
    val second by belongsTo<M2mTargetA>("second_id")
}
private class WrongSourceTargetOwner : EntSchema("wst_owner", clientName = "wrongSourceTargetOwners") {
    override val id = EntId.int()
    val bs by manyToMany<M2mTargetB>()
        .throughEntity<BadSourceJunction>(BadSourceJunction::first, BadSourceJunction::second)
}

// Junction where sourceEdge correctly targets the declaring schema
// but targetEdge points at M2mTargetA — mismatched with the M2M's
// declared <M2mTargetB>. Exercises the "not the M2M target" check
// after the source-side check passes.
private class WrongTargetTargetOwner : EntSchema("wtt_owner", clientName = "wrongTargetTargetOwners") {
    override val id = EntId.int()
    val bs by manyToMany<M2mTargetB>()
        .throughEntity<BadTargetJunction>(BadTargetJunction::owner, BadTargetJunction::wrongTarget)
}
private class BadTargetJunction : EntSchema("bad_target_junction", clientName = "badTargetJunctions") {
    override val id = EntId.int()
    val owner by belongsTo<WrongTargetTargetOwner>("owner_id")
    val wrongTarget by belongsTo<M2mTargetA>("wrong_target_id")
}

private class SamePropJunction : EntSchema("same_prop_junction", clientName = "samePropJunctions") {
    override val id = EntId.int()
    val only by belongsTo<M2mTargetA>("only_id")
}
private class SamePropOwner : EntSchema("same_prop_owner", clientName = "samePropOwners") {
    override val id = EntId.int()
    val xs by manyToMany<M2mTargetA>()
        .throughEntity<SamePropJunction>(SamePropJunction::only, SamePropJunction::only)
}

// Helper to build a schema graph with resolved edges
private fun buildRegistry(vararg schemas: EntSchema): Map<KClass<out EntSchema>, EntSchema> {
    val registry = schemas.associateBy { it::class }
    schemas.forEach { it.resolveEdges(registry) }
    return registry
}

class SchemaTest {

    // Shared schema instances, resolved once
    private val car = Car()
    private val user = User()
    private val group = Group()
    private val userGroup = UserGroup()
    private val task = Task()
    private val company = Company()

    init {
        buildRegistry(car, user, group, userGroup, task, company)
    }

    @Test
    fun `schema comment defaults to null`() {
        assertNull(user.comment)
    }

    @Test
    fun `schema comments are preserved verbatim through edge resolution`() {
        for (comment in listOf("", " \n\t", "People who can sign in.\nIncludes administrators.")) {
            val schema = object : EntSchema("accounts", clientName = "accounts", comment = comment) {
                override val id = EntId.long()
                val name by string("name")
            }

            buildRegistry(schema)

            assertEquals(comment, schema.comment)
            assertEquals(listOf("name"), schema.fields().map { it.name })
        }
    }

    @Test
    fun `fields are defined with correct types`() {
        val fields = user.fields()
        assertEquals(6, fields.size)

        val name = fields[0]
        assertEquals("name", name.name)
        assertEquals(FieldType.STRING, name.type)
        assertFalse(name.nullable)

        val age = fields[1]
        assertEquals("age", age.name)
        assertEquals(FieldType.INT, age.type)
        assertTrue(age.nullable)
    }

    @Test
    fun `field modifiers are applied`() {
        val fields = user.fields()

        val email = fields[2]
        assertTrue(email.unique)

        val role = fields[3]
        assertEquals(Role::class, role.enumClass)
        assertEquals(Role.USER, role.default)

        val active = fields[4]
        assertEquals(true, active.default)

        val createdAt = fields[5]
        assertTrue(createdAt.immutable)
    }

    @Test
    fun `edges are defined with correct targets`() {
        val edges = user.edges()
        assertEquals(1, edges.size)

        val carsEdge = edges[0]
        assertEquals("cars", carsEdge.name)
        assertTrue(carsEdge.kind is EdgeKind.HasMany)
        assertTrue(carsEdge.target is Car)
    }

    @Test
    fun `schema with no edges returns empty list`() {
        assertEquals(emptyList(), car.edges())
    }

    @Test
    fun `indexes are defined with correct fields`() {
        val indexes = user.indexes()
        assertEquals(3, indexes.size)

        val composite = indexes[0]
        assertEquals(listOf("name", "email"), composite.fields)
        assertTrue(composite.unique)

        val single = indexes[1]
        assertEquals(listOf("created_at"), single.fields)
        assertFalse(single.unique)
    }

    @Test
    fun `partial index has where clause`() {
        val indexes = user.indexes()
        val partial = indexes[2]
        assertEquals(listOf("email"), partial.fields)
        assertTrue(partial.unique)
        assertEquals("active = true", partial.where)
    }

    @Test
    fun `non-partial indexes have null where`() {
        val indexes = user.indexes()
        assertNull(indexes[0].where)
        assertNull(indexes[1].where)
    }

    @Test
    fun `schema with no indexes returns empty list`() {
        assertEquals(emptyList(), car.indexes())
    }

    @Test
    fun `inherited timestamp fields are present`() {
        val fields = company.fields()
        // Included mixins contribute 3 fields (created_at, updated_at, deleted_at),
        // plus Company's own 1 field (name) = 4 total
        assertEquals(4, fields.size)

        val createdAt = fields[0]
        assertEquals("created_at", createdAt.name)
        assertTrue(createdAt.immutable)

        val updatedAt = fields[1]
        assertEquals("updated_at", updatedAt.name)
        assertEquals(UpdateDefault.Now, updatedAt.updateDefault)

        val deletedAt = fields[2]
        assertEquals("deleted_at", deletedAt.name)
        assertTrue(deletedAt.nullable)

        val name = fields[3]
        assertEquals("name", name.name)
        assertTrue(name.unique)
    }

    @Test
    fun `inherited indexes are present`() {
        val indexes = company.indexes()
        assertEquals(1, indexes.size)
        assertEquals(listOf("deleted_at"), indexes[0].fields)
    }

    @Test
    fun `included mixins register declarations on the host schema`() {
        val post = PostWithMixins()
        assertEquals(emptyList(), post.findDeclarationProblems())

        val fields = post.fields()
        assertEquals(listOf("created_at", "updated_at", "deleted_at", "title"), fields.map { it.name })

        val indexes = post.indexes()
        assertEquals(2, indexes.size)
        assertEquals("idx_posts_deleted_at", indexes[0].name)
        assertEquals(listOf("deleted_at"), indexes[0].fields)
        assertEquals("idx_posts_created_at", indexes[1].name)
        assertEquals(listOf("created_at"), indexes[1].fields)
    }

    @Test
    fun `init include preserves declaration order at the call site`() {
        val note = NoteWithInitMixin()
        buildRegistry(note)

        val fields = note.fields()
        assertEquals(listOf("created_at", "updated_at", "body"), fields.map { it.name })
    }

    @Test
    fun `EntMixin does not expose edge declaration helpers`() {
        val names = EntMixin::class.declaredFunctions.map { it.name }.toSet()
        assertFalse("belongsTo" in names)
        assertFalse("hasMany" in names)
        assertFalse("hasOne" in names)
        assertFalse("manyToMany" in names)
    }

    @Test
    fun `edge field exposes foreign key`() {
        val edges = userGroup.edges()
        assertEquals(2, edges.size)

        val userEdge = edges[0]
        assertEquals("user", userEdge.name)
        val userKind = userEdge.kind as EdgeKind.BelongsTo
        assertEquals("user_id", userKind.field)
        assertTrue(userKind.required)

        val groupEdge = edges[1]
        assertEquals("group", groupEdge.name)
        val groupKind = groupEdge.kind as EdgeKind.BelongsTo
        assertEquals("group_id", groupKind.field)
    }

    @Test
    fun `enum field populates enumClass`() {
        val fields = task.fields()
        val status = fields[1]
        assertEquals(FieldType.ENUM, status.type)
        assertEquals(TaskStatus::class, status.enumClass)
        assertEquals(TaskStatus.TODO, status.default)
    }

    @Test
    fun `enum field on User has enumClass set`() {
        val fields = user.fields()
        val role = fields[3]
        assertEquals(FieldType.ENUM, role.type)
        assertEquals(Role::class, role.enumClass)
    }

    @Test
    fun `edge through defines join table`() {
        val edges = group.edges()
        assertEquals(1, edges.size)

        val usersEdge = edges[0]
        assertEquals("users", usersEdge.name)
        assertTrue(usersEdge.target is User)
        val m2m = usersEdge.kind as EdgeKind.ManyToMany
        assertTrue(m2m.through.junction is UserGroup)
    }

    @Test
    fun `onDelete accepted on belongsTo edge`() {
        class Owner : EntSchema("owners", clientName = "owners") { override val id = EntId.int() }
        class Pet : EntSchema("pets", clientName = "pets") {
            override val id = EntId.int()
            val owner by belongsTo<Owner>("owner_id").onDelete(OnDelete.CASCADE)
        }
        val ownerSchema = Owner()
        val petSchema = Pet()
        buildRegistry(ownerSchema, petSchema)

        val edge = petSchema.edges()[0]
        val kind = edge.kind as EdgeKind.BelongsTo
        assertEquals(OnDelete.CASCADE, kind.onDelete)
    }

    @Test
    fun `onDelete SET_NULL rejected on required edge`() {
        class Owner : EntSchema("owners", clientName = "owners") { override val id = EntId.int() }
        class Pet : EntSchema("pets", clientName = "pets") {
            override val id = EntId.int()
            val owner by belongsTo<Owner>("owner_id")
                .onDelete(OnDelete.SET_NULL)
        }
        val ownerSchema = Owner()
        val petSchema = Pet()
        buildRegistry(ownerSchema, petSchema)

        assertFailsWith<IllegalStateException> {
            petSchema.edges()
        }
    }

    @Test
    fun `onDelete SET_NULL accepted on non-required edge`() {
        class Owner : EntSchema("owners", clientName = "owners") { override val id = EntId.int() }
        class Pet : EntSchema("pets", clientName = "pets") {
            override val id = EntId.int()
            val owner by belongsTo<Owner>("owner_id").nullable().onDelete(OnDelete.SET_NULL)
        }
        val ownerSchema = Owner()
        val petSchema = Pet()
        buildRegistry(ownerSchema, petSchema)

        val edge = petSchema.edges()[0]
        val kind = edge.kind as EdgeKind.BelongsTo
        assertEquals(OnDelete.SET_NULL, kind.onDelete)
    }

    @Test
    fun `onUpdate accepted on belongsTo edge`() {
        class Owner : EntSchema("owners", clientName = "owners") { override val id = EntId.int() }
        class Pet : EntSchema("pets", clientName = "pets") {
            override val id = EntId.int()
            val owner by belongsTo<Owner>("owner_id").onUpdate(OnUpdate.CASCADE)
        }
        val ownerSchema = Owner()
        val petSchema = Pet()
        buildRegistry(ownerSchema, petSchema)

        val edge = petSchema.edges()[0]
        val kind = edge.kind as EdgeKind.BelongsTo
        assertEquals(OnUpdate.CASCADE, kind.onUpdate)
    }

    @Test
    fun `an edge with no onUpdate declares no update action`() {
        class Owner : EntSchema("owners", clientName = "owners") { override val id = EntId.int() }
        class Pet : EntSchema("pets", clientName = "pets") {
            override val id = EntId.int()
            val owner by belongsTo<Owner>("owner_id")
        }
        val ownerSchema = Owner()
        val petSchema = Pet()
        buildRegistry(ownerSchema, petSchema)

        val edge = petSchema.edges()[0]
        val kind = edge.kind as EdgeKind.BelongsTo
        assertNull(kind.onUpdate)
    }

    @Test
    fun `onUpdate SET_NULL rejected on required edge`() {
        class Owner : EntSchema("owners", clientName = "owners") { override val id = EntId.int() }
        class Pet : EntSchema("pets", clientName = "pets") {
            override val id = EntId.int()
            val owner by belongsTo<Owner>("owner_id")
                .onUpdate(OnUpdate.SET_NULL)
        }
        val ownerSchema = Owner()
        val petSchema = Pet()
        buildRegistry(ownerSchema, petSchema)

        val error = assertFailsWith<IllegalStateException> {
            petSchema.edges()
        }
        assertContains(error.message!!, "onUpdate SET_NULL is incompatible with required edges")
    }

    @Test
    fun `onUpdate SET_NULL accepted on non-required edge`() {
        class Owner : EntSchema("owners", clientName = "owners") { override val id = EntId.int() }
        class Pet : EntSchema("pets", clientName = "pets") {
            override val id = EntId.int()
            val owner by belongsTo<Owner>("owner_id").nullable().onUpdate(OnUpdate.SET_NULL)
        }
        val ownerSchema = Owner()
        val petSchema = Pet()
        buildRegistry(ownerSchema, petSchema)

        val edge = petSchema.edges()[0]
        val kind = edge.kind as EdgeKind.BelongsTo
        assertEquals(OnUpdate.SET_NULL, kind.onUpdate)
    }

    @Test
    fun `belongsTo accepts a constraint name`() {
        class Owner : EntSchema("owners", clientName = "owners") { override val id = EntId.int() }
        class Pet : EntSchema("pets", clientName = "pets") {
            override val id = EntId.int()
            val owner by belongsTo<Owner>("owner_id", constraintName = "fk_pet_owner")
        }
        val ownerSchema = Owner()
        val petSchema = Pet()
        buildRegistry(ownerSchema, petSchema)

        val edge = petSchema.edges()[0]
        val kind = edge.kind as EdgeKind.BelongsTo
        assertEquals("fk_pet_owner", kind.constraintName)
    }

    @Test
    fun `an edge with no constraint name declares none`() {
        class Owner : EntSchema("owners", clientName = "owners") { override val id = EntId.int() }
        class Pet : EntSchema("pets", clientName = "pets") {
            override val id = EntId.int()
            val owner by belongsTo<Owner>("owner_id")
        }
        val ownerSchema = Owner()
        val petSchema = Pet()
        buildRegistry(ownerSchema, petSchema)

        val edge = petSchema.edges()[0]
        val kind = edge.kind as EdgeKind.BelongsTo
        assertNull(kind.constraintName)
    }

    @Test
    fun `belongsTo accepts any constraint name PostgreSQL accepts`() {
        class Owner : EntSchema("owners", clientName = "owners") { override val id = EntId.int() }
        class Pet(foreignKeyName: String) : EntSchema("pets", clientName = "pets") {
            override val id = EntId.int()
            val owner by belongsTo<Owner>("owner_id", constraintName = foreignKeyName)
        }
        val existingDatabaseNames = listOf(
            "fk_wiki_users_user_id__id",
            "FK_Pet_Owner",
            "pets to owners.v2\$",
            "has \"quotes\"",
            "ключ",
        )

        for (name in existingDatabaseNames) {
            val ownerSchema = Owner()
            val petSchema = Pet(name)
            buildRegistry(ownerSchema, petSchema)

            val kind = petSchema.edges()[0].kind as EdgeKind.BelongsTo
            assertEquals(name, kind.constraintName)
        }
    }

    @Test
    fun `belongsTo rejects an empty constraint name`() {
        class Owner : EntSchema("owners", clientName = "owners") { override val id = EntId.int() }
        class Pet : EntSchema("pets", clientName = "pets") {
            override val id = EntId.int()
            val owner by belongsTo<Owner>("owner_id", constraintName = "")
        }

        val error = assertFailsWith<IllegalArgumentException> { Pet() }

        assertEquals("Foreign key name must not be empty", error.message)
    }

    @Test
    fun `belongsTo rejects a constraint name with a NUL character`() {
        class Owner : EntSchema("owners", clientName = "owners") { override val id = EntId.int() }
        class Pet : EntSchema("pets", clientName = "pets") {
            override val id = EntId.int()
            val owner by belongsTo<Owner>("owner_id", constraintName = "fk_pet\u0000owner")
        }

        val error = assertFailsWith<IllegalArgumentException> { Pet() }

        assertEquals("Foreign key name must not contain a NUL character", error.message)
    }

    @Test
    fun `manyToMany requires through`() {
        class Owner : EntSchema("owners", clientName = "owners") {
            override val id = EntId.long()
            val groups by manyToMany<Group>()
        }
        val owner = Owner()
        val error = assertFailsWith<IllegalStateException> {
            owner.resolveEdges(mapOf(Owner::class to owner, Group::class to Group()))
        }
        assertContains(error.message!!, "must declare a write model")
    }

    @Test
    fun `immutable field with updateDefaultNow is rejected`() {
        assertFailsWith<IllegalStateException> {
            InstantFieldBuilder("updated_at")
                .immutable()
                .updateDefaultNow()
                .build()
        }
    }

    @Test
    fun `non-finite double default is rejected`() {
        assertFailsWith<IllegalStateException> {
            DoubleFieldBuilder("ratio").default(Double.NaN).build()
        }
        assertFailsWith<IllegalStateException> {
            DoubleFieldBuilder("ratio").default(Double.POSITIVE_INFINITY).build()
        }
    }

    @Test
    fun `non-finite float default is rejected`() {
        assertFailsWith<IllegalStateException> {
            FloatFieldBuilder("ratio").default(Float.NEGATIVE_INFINITY).build()
        }
    }

    @Test
    fun `empty index is rejected`() {
        assertFailsWith<IllegalArgumentException> {
            IndexBuilder("idx_empty", emptyList()).build()
        }
    }

    @Test
    fun `duplicate semantic indexes are rejected`() {
        class Duped : EntSchema("duped", clientName = "dupeds") {
            override val id = EntId.int()
            val email by string("email")
            val a = index("idx_a", email)
            val b = index("idx_b", email)
        }
        val schema = Duped()
        buildRegistry(schema)
        assertFailsWith<IllegalArgumentException> {
            schema.indexes()
        }
    }

    @Test
    fun `same columns with different uniqueness are allowed`() {
        class Allowed : EntSchema("allowed", clientName = "alloweds") {
            override val id = EntId.int()
            val email by string("email")
            val a = index("idx_a", email)
            val b = index("idx_b", email).unique()
        }
        val schema = Allowed()
        buildRegistry(schema)
        assertEquals(2, schema.indexes().size)
    }

    @Test
    fun `same columns with different where clauses are allowed`() {
        class Allowed : EntSchema("allowed", clientName = "alloweds") {
            override val id = EntId.int()
            val email by string("email")
            val a = index("idx_a", email).where("active = true")
            val b = index("idx_b", email).where("deleted_at IS NULL")
        }
        val schema = Allowed()
        buildRegistry(schema)
        assertEquals(2, schema.indexes().size)
    }

    @Test
    fun `explicit unique index duplicating field unique is rejected`() {
        class Duped : EntSchema("duped", clientName = "dupeds") {
            override val id = EntId.int()
            val email by string("email").uniqueIndex()
            val idx = index("idx_email", email).unique()
        }
        val schema = Duped()
        buildRegistry(schema)
        assertFailsWith<IllegalArgumentException> {
            schema.indexes()
        }
    }

    @Test
    fun `non-unique index on unique field is allowed`() {
        class Allowed : EntSchema("allowed", clientName = "alloweds") {
            override val id = EntId.int()
            val email by string("email").uniqueIndex()
            val idx = index("idx_email", email) // not unique — different shape
        }
        val schema = Allowed()
        buildRegistry(schema)
        assertEquals(1, schema.indexes().size)
    }

    @Test
    fun `enum default rejects mismatched internal enum metadata`() {
        assertFailsWith<IllegalArgumentException> {
            EnumFieldBuilder<OnDelete>("priority").apply {
                setEnumClass(TaskStatus::class)
                default(OnDelete.CASCADE)
            }.build()
        }
    }

    @Test
    fun `typed enum default accepts constant from correct enum class`() {
        val field = EnumFieldBuilder<TaskStatus>("priority").apply {
            setEnumClass(TaskStatus::class)
            default(TaskStatus.TODO)
        }.build()
        assertEquals(TaskStatus.TODO, field.default)
    }

    @Test
    fun `resolveEdges resolves each edge against the registry it is given`() {
        val owner = User()
        val firstCar = Car()
        val secondCar = Car()

        buildRegistry(owner, firstCar)
        assertSame(firstCar, owner.edges().single().target)

        buildRegistry(owner, secondCar)
        assertSame(secondCar, owner.edges().single().target)
    }

    @Test
    fun `resolveEdges resolves the edges of a list of schemas among themselves`() {
        val owner = User()
        val ownedCar = Car()

        EntSchema.resolveEdges(listOf(owner, ownedCar))

        assertSame(ownedCar, owner.edges().single().target)
    }

    @Test
    fun `edges cannot be accessed before they are resolved`() {
        class Unresolved : EntSchema("unresolved", clientName = "unresolveds") {
            override val id = EntId.int()
            val something by hasMany<Car>()
        }
        val schema = Unresolved()

        assertFailsWith<IllegalStateException> {
            schema.edges()
        }
    }

    @Test
    fun `computed getter inverse is rejected when edges are resolved`() {
        val err = assertFailsWith<IllegalStateException> {
            buildRegistry(ComputedGetterTarget(), ComputedGetterSource())
        }
        assertContains(err.message!!, "computed getter")
    }

    @Test
    fun `computed getter declaration is reported as a declaration problem`() {
        val problem = ComputedGetterTarget().findDeclarationProblems().single()
        assertContains(problem, "'items'")
        assertContains(problem, "never bound")
    }

    @Test
    fun `computed getter through is rejected when edges are resolved`() {
        val err = assertFailsWith<IllegalStateException> {
            buildRegistry(M2mSide(), ComputedGetterJunction(), ComputedGetterOwner())
        }
        assertContains(err.message!!, "computed getter")
    }

    @Test
    fun `manyToMany rejects same junction property as both source and target`() {
        val err = assertFailsWith<IllegalStateException> {
            buildRegistry(M2mTargetA(), SamePropJunction(), SamePropOwner())
        }
        assertContains(err.message!!, "sourceEdge and targetEdge are the same junction property")
    }

    @Test
    fun `manyToMany rejects sourceEdge that does not target the declaring schema`() {
        val err = assertFailsWith<IllegalStateException> {
            buildRegistry(M2mTargetA(), M2mTargetB(), BadSourceJunction(), WrongSourceTargetOwner())
        }
        assertContains(err.message!!, "sourceEdge")
        assertContains(err.message!!, "not the declaring schema")
    }

    @Test
    fun `manyToMany rejects targetEdge that does not target the M2M target`() {
        val err = assertFailsWith<IllegalStateException> {
            buildRegistry(M2mTargetA(), M2mTargetB(), BadTargetJunction(), WrongTargetTargetOwner())
        }
        assertContains(err.message!!, "not the M2M target")
    }

    @Test
    fun `clientName must be a lower-camel Kotlin identifier`() {
        // clientName is emitted verbatim as `client.<name>`, so anything
        // that isn't a Kotlin identifier would produce uncompilable
        // generated source. Storage-shaped (snake_case) names are the
        // likely mistake, since tableName right next to it requires them.
        val invalid = listOf(
            "user_accounts",  // snake_case belongs to storage names
            "UserAccounts",   // leading uppercase is a type name, not a property
            "1users",         // cannot start with a digit
            "users!",         // punctuation
            "",               // empty
            "user accounts",  // whitespace
        )
        for (name in invalid) {
            val err = assertFailsWith<IllegalArgumentException>("expected reject for '$name'") {
                object : EntSchema("client_name_check", clientName = name) {
                    override val id = EntId.long()
                }
            }
            assertContains(err.message!!, "not a valid generated API name")
        }
    }

    @Test
    fun `clientName that is a Kotlin hard keyword is rejected`() {
        val err = assertFailsWith<IllegalArgumentException> {
            object : EntSchema("client_kw_check", clientName = "object") {
                override val id = EntId.long()
            }
        }
        assertContains(err.message!!, "Kotlin reserved keyword")
        assertContains(err.message!!, "'object'")
    }

    @Test
    fun `clientName is independent of tableName and is emitted verbatim`() {
        // The whole point of the explicit client name: no inflection, no
        // derivation from the table. An irregular or intentionally
        // singular term survives exactly as written.
        val irregular = object : EntSchema("people", clientName = "people") {
            override val id = EntId.long()
        }
        assertEquals("people", irregular.clientName)
        assertEquals("people", irregular.tableName)

        val divergent = object : EntSchema("legacy_usr_acct", clientName = "accounts") {
            override val id = EntId.long()
        }
        assertEquals("accounts", divergent.clientName)
        assertEquals("legacy_usr_acct", divergent.tableName)

        val uncountable = object : EntSchema("news_items", clientName = "news") {
            override val id = EntId.long()
        }
        assertEquals("news", uncountable.clientName)
    }

    @Test
    fun `a Kotlin hard keyword is a valid storage name`() {
        // Storage strings reach generated source only as string literals
        // and SQL only as quoted identifiers, so they are unconstrained
        // by Kotlin's grammar. The declaration names the API.
        val schema = object : EntSchema("object", clientName = "kwCheck") {
            override val id = EntId.long()
            val category by string("class")
            val whenever by instant("when")
        }
        assertEquals("object", schema.tableName)
        assertEquals(
            listOf("class", "when"),
            schema.fields().map { it.name },
        )
        assertEquals(
            listOf("category", "whenever"),
            schema.fields().map { it.declarationName },
        )
    }

    @Test
    fun `every Kotlin hard keyword is accepted as a storage name`() {
        // Sweep the same list the API-name validator rejects, so the two
        // vocabularies stay explicitly opposed.
        val keywords = listOf(
            "as", "break", "class", "continue", "do", "else", "false",
            "for", "fun", "if", "in", "interface", "is", "null",
            "object", "package", "return", "super", "this", "throw",
            "true", "try", "typealias", "typeof", "val", "var", "when",
            "while",
        )
        for (kw in keywords) {
            val schema = object : EntSchema("kw_$kw", clientName = "kw$kw") {
                override val id = EntId.long()
                val f by string(kw)
            }
            assertEquals(kw, schema.fields().single().name, "storage name '$kw' must be accepted")
            assertEquals("f", schema.fields().single().declarationName)
        }
    }

}
