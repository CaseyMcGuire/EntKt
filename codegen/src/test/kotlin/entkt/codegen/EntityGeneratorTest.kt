package entkt.codegen

import com.squareup.kotlinpoet.TypeSpec
import entkt.codegen.entity.EntityGenerator
import entkt.codegen.fixtures.Car
import entkt.codegen.fixtures.Ticket
import entkt.codegen.fixtures.User
import entkt.codegen.metadata.EntityGenerationSpec
import entkt.runtime.entity.EntEntity
import entkt.schema.EntId
import entkt.schema.EntSchema
import entkt.schema.FieldType
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals

// Test helper schemas for edge tests that need named file-level classes
// (reified type params can't reference anonymous/local types from other anonymous objects)

private class IdxParentSchema : EntSchema("parents", clientName = "idxParentSchemas") {
    override val id = EntId.int()
    val name by string("name")
}

private class IdxChildSchema : EntSchema("children", clientName = "idxChildSchemas") {
    override val id = EntId.int()
    val title by string("title")
    val author by belongsTo<IdxParentSchema>("author_id")
    val byAuthor = index("idx_author", author.fk)
}

private class EdgeCommentTargetSchema : EntSchema("authors", clientName = "edgeCommentTargetSchemas") {
    override val id = EntId.long()
    val title by string("title")
}

private class EdgeCommentSourceSchema : EntSchema("posts", clientName = "edgeCommentSourceSchemas") {
    override val id = EntId.int()
    val name by string("name")
    val author by belongsTo<EdgeCommentTargetSchema>("author_id").comment("The author of this post")
}

private class CommentPostSchema : EntSchema("posts", clientName = "commentPostSchemas") {
    override val id = EntId.int()
    val title by string("title")
    val author by belongsTo<CommentAuthorSchema>("author_id").inverse(CommentAuthorSchema::posts)
}

private class CommentAuthorSchema : EntSchema("authors", clientName = "commentAuthorSchemas") {
    override val id = EntId.int()
    val name by string("name")
    val posts by hasMany<CommentPostSchema>().comment("All posts authored by this user")
}

private class BlobSchema : EntSchema("blobs", clientName = "blobSchemas") {
    override val id = EntId.int()
    val payload by bytes("payload")
    val thumb by bytes("thumb").nullable()
    val label by string("label")
}

class EntityGeneratorTest {

    private val generator = EntityGenerator("com.example.ent")

    @Test
    fun `generates entity data class with fields`() {
        val car = Car()
        EntSchema.resolveEdges(listOf(car, User()))
        val output = generator.generateFileSpec(EntityGenerationSpec.from(car)).toString()

        assert(output.contains("data class Car")) { "Should generate data class\n$output" }
        assert(output.contains("val id: Int")) { "Should have int id\n$output" }
        assert(output.contains("val model: String")) { "Should have model field\n$output" }
        assert(output.contains("val year: Int")) { "Should have year field\n$output" }
        assert(output.contains("val price: Float?")) { "Should have nullable price\n$output" }
    }

    @Test
    fun `generates entity with UUID id`() {
        val user = User()
        EntSchema.resolveEdges(listOf(user, Car()))
        val output = generator.generateFileSpec(EntityGenerationSpec.from(user)).toString()

        assert(output.contains("val id: UUID")) { "Should have UUID id\n$output" }
    }

    @Test
    fun `EntId factories, entity contracts, and generated supertypes stay in sync`() {
        val contractsByType = mapOf(
            FieldType.INT to EntEntity.IntId::class.java,
            FieldType.LONG to EntEntity.LongId::class.java,
            FieldType.UUID to EntEntity.UuidId::class.java,
            FieldType.STRING to EntEntity.StringId::class.java,
        )
        val idFactories = EntId.Companion::class.java.declaredMethods
            .filter { method ->
                !method.isSynthetic &&
                    method.parameterCount == 0 &&
                    method.returnType == EntId::class.java
            }
            .associate { method ->
                method.name to (method.invoke(EntId.Companion) as EntId)
            }

        assertEquals(
            contractsByType.keys,
            idFactories.values.mapTo(linkedSetOf()) { it.type },
            "Every EntId factory must have a matching EntEntity ID contract",
        )
        assertEquals(
            contractsByType.values.toSet(),
            EntEntity::class.java.permittedSubclasses.toSet(),
            "EntEntity must expose exactly one sealed contract for every supported EntId type",
        )

        class IdRecord(factoryName: String, entId: EntId) : EntSchema(
            "${factoryName}_records",
            clientName = "${factoryName}Records",
        ) {
            override val id: EntId = entId
        }

        idFactories.forEach { (factoryName, entId) ->
            val schema = IdRecord(factoryName, entId)
            EntSchema.resolveEdges(listOf(schema))

            val output = generator.generateFileSpec(EntityGenerationSpec.from(schema)).toString()
            val contract = contractsByType.getValue(entId.type)

            assert(output.contains("EntEntity.${contract.simpleName}")) {
                "EntId.$factoryName() must generate ${contract.canonicalName}\n$output"
            }
        }
    }

    @Test
    fun `generates entity with inherited fields`() {
        val user = User()
        EntSchema.resolveEdges(listOf(user, Car()))
        val output = generator.generateFileSpec(EntityGenerationSpec.from(user)).toString()

        assert(output.contains("val createdAt: Instant")) { "Should have createdAt\n$output" }
        assert(output.contains("val updatedAt: Instant")) { "Should have updatedAt\n$output" }
    }

    @Test
    fun `converts snake_case fields to camelCase Kotlin properties`() {
        val user = User()
        EntSchema.resolveEdges(listOf(user, Car()))
        val output = generator.generateFileSpec(EntityGenerationSpec.from(user)).toString()

        // Kotlin property names use camelCase...
        assert(output.contains("val createdAt: Instant")) { "Should convert created_at to createdAt\n$output" }
        assert(output.contains("val updatedAt: Instant")) { "Should convert updated_at to updatedAt\n$output" }
        // ...but the snake_case raw name survives as the column ref's
        // constructor argument (used as the predicate field name).
        assert(output.contains("ComparableColumn<User, Instant>(\"created_at\")")) {
            "Column ref should carry the raw snake_case name\n$output"
        }
    }

    @Test
    fun `optional fields are nullable with default null`() {
        val user = User()
        EntSchema.resolveEdges(listOf(user, Car()))
        val output = generator.generateFileSpec(EntityGenerationSpec.from(user)).toString()

        assert(output.contains("val age: Int? = null")) { "Should have nullable age with default null\n$output" }
    }

    @Test
    fun `generates correct package`() {
        val car = Car()
        EntSchema.resolveEdges(listOf(car, User()))
        val file = generator.generateFileSpec(EntityGenerationSpec.from(car))
        assertEquals("com.example.ent", file.packageName)
    }

    @Test
    fun `entity companion has no I_O entry points (those live on the repo)`() {
        val car = Car()
        EntSchema.resolveEdges(listOf(car, User()))
        val output = generator.generateFileSpec(EntityGenerationSpec.from(car)).toString()

        assert(output.contains("companion object")) { "Should still have companion object for column refs\n$output" }
        assert(!output.contains("fun create(")) {
            "create() should live on CarRepo, not on the entity companion\n$output"
        }
        assert(!output.contains("fun query(")) {
            "query() should live on CarRepo, not on the entity companion\n$output"
        }
    }

    @Test
    fun `entity has no instance update method (it lives on the repo)`() {
        val car = Car()
        EntSchema.resolveEdges(listOf(car, User()))
        val output = generator.generateFileSpec(EntityGenerationSpec.from(car)).toString()

        assert(!output.contains("fun update(")) {
            "update() should live on CarRepo, not on the entity instance\n$output"
        }
    }

    @Test
    fun `emits a typed id column ref on the companion`() {
        // Lets callers compose an id filter via the same DSL as other
        // columns — `where(Car.id eq 42)` — instead of falling back to
        // `Predicate.Leaf("id", Op.EQ, 42)`. The id type follows the
        // schema's `id` declaration.
        val car = Car()
        EntSchema.resolveEdges(listOf(car, User()))
        val output = generator.generateFileSpec(EntityGenerationSpec.from(car)).toString()

        // Car uses EntId.int() so the column ref is IntegralColumn<Int>
        assert(output.contains("val id: IntegralColumn<Car, Int> = IntegralColumn<Car, Int>(\"id\")")) {
            "Should emit IntegralColumn<Car, Int> for id on Car (which declares EntId.int())\n$output"
        }
    }

    @Test
    fun `id column ref type follows the schema's id declaration`() {
        // User uses EntId.uuid() → OrderedColumn<UUID>: it sorts, ranges and
        // groups, and is not a ComparableColumn.
        val user = User()
        EntSchema.resolveEdges(listOf(user, Car()))
        val output = generator.generateFileSpec(EntityGenerationSpec.from(user)).toString()

        assert(output.contains("val id: OrderedColumn<User, UUID> = OrderedColumn<User, UUID>(\"id\")")) {
            "Should emit OrderedColumn<User, UUID> for id on User (which declares EntId.uuid())\n$output"
        }
    }

    @Test
    fun `a foreign key to a uuid id is an ordered column`() {
        val user = User()
        val car = Car()
        EntSchema.resolveEdges(listOf(user, car))
        val output = generator.generateFileSpec(EntityGenerationSpec.from(car)).toString()
            .replace("\\s+".toRegex(), " ")

        assert(output.contains("val userId: OrderedColumn<Car, UUID> = OrderedColumn<Car, UUID>(\"user_id\")")) {
            "Should emit OrderedColumn<Car, UUID> for the foreign key to User\n$output"
        }
    }

    @Test
    fun `emits typed column refs on the companion for each field`() {
        val car = Car()
        EntSchema.resolveEdges(listOf(car, User()))
        val output = generator.generateFileSpec(EntityGenerationSpec.from(car)).toString()

        assert(output.contains("val model: StringColumn<Car> = StringColumn<Car>(\"model\")")) {
            "Should have StringColumn<Car> for model\n$output"
        }
        assert(output.contains("val year: IntegralColumn<Car, Int> = IntegralColumn<Car, Int>(\"year\")")) {
            "Should have IntegralColumn<Car, Int> for year\n$output"
        }
        // KotlinPoet wraps the price column over two lines because
        // the doubled `NullableFloatingColumn<Car, Float>` initializer
        // pushes the line past KotlinPoet's column threshold. Check the
        // type declaration and the initializer-call substring separately.
        assert(output.contains("val price: NullableFloatingColumn<Car, Float>")) {
            "Should have NullableFloatingColumn<Car, Float> for optional price\n$output"
        }
        assert(output.contains("NullableFloatingColumn<Car, Float>(\"price\")")) {
            "Should have NullableFloatingColumn<Car, Float>(\"price\") initializer\n$output"
        }
    }

    @Test
    fun `emits GroupableScalarColumn (non-comparable) for bool fields`() {
        val user = User()
        EntSchema.resolveEdges(listOf(user, Car()))
        val output = generator.generateFileSpec(EntityGenerationSpec.from(user)).toString()

        // GroupableScalarColumn<User, Boolean> is long enough that KotlinPoet wraps
        // the `= ` onto the next line, so check the decl and initializer separately.
        assert(output.contains("val active: GroupableScalarColumn<User, Boolean>")) {
            "Should have GroupableScalarColumn<User, Boolean> for active\n$output"
        }
        assert(output.contains("GroupableScalarColumn<User, Boolean>(\"active\")")) {
            "Should have GroupableScalarColumn<User, Boolean>(\"active\") initializer\n$output"
        }
    }

    @Test
    fun `column refs use snake_case for the column name`() {
        val user = User()
        EntSchema.resolveEdges(listOf(user, Car()))
        val output = generator.generateFileSpec(EntityGenerationSpec.from(user)).toString()

        // Property name is camelCase, but the column name carried into
        // the Predicate should be the raw field name.
        // Same line-wrap reason as the NullableComparableColumn<Car, Float>
        // case above — doubled long generic types push past KotlinPoet's
        // column limit, so the `= ` and initializer land on the next
        // line. Check declaration + initializer separately.
        assert(output.contains("val createdAt: ComparableColumn<User, Instant>")) {
            "Should declare createdAt with ComparableColumn<User, Instant>\n$output"
        }
        assert(output.contains("ComparableColumn<User, Instant>(\"created_at\")")) {
            "Should use snake_case column name in the initializer\n$output"
        }
    }

    @Test
    fun `emits an EdgeRef on the companion for each declared edge`() {
        val user = User()
        val car = Car()
        EntSchema.resolveEdges(listOf(user, car))
        val output = generator.generateFileSpec(EntityGenerationSpec.from(user)).toString()
            .replace("\\s+".toRegex(), " ")

        assert(output.contains("import entkt.query.EdgeRef")) {
            "Should import EdgeRef\n$output"
        }
        assert(output.contains("val cars: EdgeRef<User, Car, CarQueryScope> = EdgeRef(\"cars\") { CarQueryScope(NoopDriver) }")) {
            "Should emit a typed EdgeRef<Source, Target, Q> for the cars edge wired to NoopDriver\n$output"
        }
    }

    @Test
    fun `generated SCHEMA includes unique flag on unique columns`() {
        val user = User()
        EntSchema.resolveEdges(listOf(user, Car()))
        val output = generator.generateFileSpec(EntityGenerationSpec.from(user)).toString()

        // email is declared .uniqueIndex() so the generated ColumnMetadata should carry hasUniqueIndex = true
        assert(output.contains("hasUniqueIndex = true")) {
            "Should emit hasUniqueIndex = true for the email column\n$output"
        }
    }

    @Test
    fun `generated SCHEMA includes indexes from the schema`() {
        val user = User()
        EntSchema.resolveEdges(listOf(user, Car()))
        val output = generator.generateFileSpec(EntityGenerationSpec.from(user)).toString()

        assert(output.contains("IndexMetadata")) {
            "Should emit IndexMetadata entries\n$output"
        }
        assert(output.contains("\"name\", \"email\"")) {
            "Should include the composite unique index from User\n$output"
        }
        // created_at index comes from the schema directly
        assert(output.contains("\"created_at\"")) {
            "Should include the created_at index\n$output"
        }
    }

    @Test
    fun `generated SCHEMA includes where clause for partial indexes`() {
        val user = User()
        EntSchema.resolveEdges(listOf(user, Car()))
        val output = generator.generateFileSpec(EntityGenerationSpec.from(user)).toString()

        assert(Regex("""whereClause\s*=\s*"active = true"""").containsMatchIn(output)) {
            "Should emit where clause for partial index\n$output"
        }
    }

    @Test
    fun `entity with edges gets an Edges inner data class`() {
        val user = User()
        val car = Car()
        EntSchema.resolveEdges(listOf(user, car))
        val output = generator.generateFileSpec(EntityGenerationSpec.from(user)).toString()

        assert(output.contains("data class Edges")) {
            "Should generate inner Edges data class\n$output"
        }
        assert(output.contains("val edges: Edges = Edges()")) {
            "Should have edges property with default\n$output"
        }
    }

    @Test
    fun `Edges class has list property for to-many edges`() {
        val user = User()
        val car = Car()
        EntSchema.resolveEdges(listOf(user, car))
        val output = generator.generateFileSpec(EntityGenerationSpec.from(user)).toString()

        assert(output.contains("val cars: EdgeState<List<Car>> = EdgeState.Unloaded")) {
            "To-many edge should produce an EdgeState list property defaulting to Unloaded\n$output"
        }
        assert(output.contains("import entkt.runtime.query.EdgeState")) {
            "Entity file should import EdgeState\n$output"
        }
    }

    @Test
    fun `entity without edges does not get Edges class`() {
        val ticket = Ticket()
        EntSchema.resolveEdges(listOf(ticket))
        val output = generator.generateFileSpec(EntityGenerationSpec.from(ticket)).toString()

        assert(!output.contains("data class Edges")) {
            "Entity with no edges should not have Edges class\n$output"
        }
        assert(!output.contains("val edges:")) {
            "Entity with no edges should not have edges property\n$output"
        }
    }

    @Test
    fun `typed enum field emits the Kotlin enum type on the entity`() {
        val ticket = Ticket()
        EntSchema.resolveEdges(listOf(ticket))
        val output = generator.generateFileSpec(EntityGenerationSpec.from(ticket)).toString()

        assert(output.contains("val priority: Priority")) {
            "Should use the Kotlin enum type\n$output"
        }
    }

    @Test
    fun `typed enum column ref uses EnumColumn`() {
        val ticket = Ticket()
        EntSchema.resolveEdges(listOf(ticket))
        val output = generator.generateFileSpec(EntityGenerationSpec.from(ticket)).toString()

        assert(output.contains("val priority: EnumColumn<Ticket, Priority> = EnumColumn<Ticket, Priority>(\"priority\")")) {
            "Should emit EnumColumn parameterized with entity and enum classes\n$output"
        }
        // The enum column carries a name-decode lambda so it can be an aggregate
        // group key (the `it` form distinguishes it from the fromRow valueOf).
        assert(output.contains("Priority.valueOf(it)")) {
            "EnumColumn should carry the enum-decode lambda\n$output"
        }
    }

    @Test
    fun `typed enum fromRow uses valueOf`() {
        val ticket = Ticket()
        EntSchema.resolveEdges(listOf(ticket))
        val output = generator.generateFileSpec(EntityGenerationSpec.from(ticket)).toString()

        assert(output.contains("priority = Priority.valueOf(row[\"priority\"] as String)")) {
            "Should convert via valueOf in fromRow\n$output"
        }
    }

    @Test
    fun `second typed enum also uses enum type and EnumColumn`() {
        val ticket = Ticket()
        EntSchema.resolveEdges(listOf(ticket))
        val output = generator.generateFileSpec(EntityGenerationSpec.from(ticket)).toString()

        assert(output.contains("val category: Category")) {
            "Second typed enum should use the Kotlin enum type\n$output"
        }
        assert(output.contains("val category: EnumColumn<Ticket, Category> = EnumColumn<Ticket, Category>(\"category\")")) {
            "Second typed enum should use EnumColumn<Ticket, Category>\n$output"
        }
    }

    @Test
    fun `fromRow does not reference edges`() {
        val user = User()
        val car = Car()
        EntSchema.resolveEdges(listOf(user, car))
        val output = generator.generateFileSpec(EntityGenerationSpec.from(user)).toString()

        val fromRowBlock = output.substringAfter("fun fromRow").substringBefore("}")
        assert(!fromRowBlock.contains("edges")) {
            "fromRow should not reference edges — it uses the default\n$fromRowBlock"
        }
    }

    @Test
    fun `index can target synthesized edge FK column`() {
        val parent = IdxParentSchema()
        val child = IdxChildSchema()
        EntSchema.resolveEdges(listOf(parent, child))
        // Should not throw — author_id is a synthesized edge FK column
        val output = generator.generateFileSpec(EntityGenerationSpec.from(child)).toString()
        assert(output.contains("IndexMetadata(columnNames = listOf(\"author_id\")")) {
            "Should emit IndexMetadata for the .fk index on synthesized FK column\n$output"
        }
    }

    @Test
    fun `sensitive field is redacted in generated toString`() {
        class Account : EntSchema("accounts", clientName = "accounts") {
            override val id = EntId.int()
            val name by string("name")
            val password by string("password").sensitive()
        }
        val schema = Account()
        EntSchema.resolveEdges(listOf(schema))
        val output = generator.generateFileSpec(EntityGenerationSpec.from(schema)).toString()

        assert(output.contains("override fun toString(): String")) {
            "Should generate explicit toString override\n$output"
        }
        assert(output.contains("password=<redacted by EntKt>")) {
            "Sensitive field should be redacted\n$output"
        }
        assert(output.contains("\$name")) {
            "Non-sensitive field should use interpolation\n$output"
        }
        assert(!output.contains("\$password")) {
            "Sensitive field should not be interpolated\n$output"
        }
    }

    @Test
    fun `redacted toString displays array fields by content and preserves patch wrappers`() {
        class Packet : EntSchema("packets", clientName = "packets") {
            override val id = EntId.long()
            val secret by json<ByteArray>("secret").sensitive()
            val bytes by json<ByteArray>("bytes").nullable()
            val labels by json<Array<String>>("labels").nullable()
        }

        val files = EntGenerator("com.example.ent", TEST_VIEWER_TYPE)
            .generateFileSpecs(listOf(Packet()))
            .associateBy { it.name }
        val entity = files.getValue("Packet").toString()
        assertContains(entity, "secret=<redacted by EntKt>")
        assertContains(entity, "bytes=\${bytes.contentToString()}")
        assertContains(entity, "labels=\${labels.contentToString()}")

        val patch = files.getValue("PacketUpdatePatch").members
            .filterIsInstance<TypeSpec>()
            .single { it.name == "PacketUpdatePatch" }
        assertContains(patch.toString(), "bytes=\$bytes")
    }

    @Test
    fun `no toString override when no sensitive fields`() {
        val car = Car()
        EntSchema.resolveEdges(listOf(car, User()))
        val output = generator.generateFileSpec(EntityGenerationSpec.from(car)).toString()

        assert(!output.contains("override fun toString()")) {
            "Should not generate toString when no fields are sensitive\n$output"
        }
    }

    @Test
    fun `field comment emits KDoc on entity property`() {
        class Commented : EntSchema("commenteds", clientName = "commenteds") {
            override val id = EntId.int()
            val name by string("name").comment("The user's display name")
        }
        val schema = Commented()
        EntSchema.resolveEdges(listOf(schema))
        val output = generator.generateFileSpec(EntityGenerationSpec.from(schema)).toString()

        assert(output.contains("The user's display name")) {
            "Should emit field comment as KDoc\n$output"
        }
    }

    @Test
    fun `edge comment emits KDoc on Edges property`() {
        val author = CommentAuthorSchema()
        val post = CommentPostSchema()
        EntSchema.resolveEdges(listOf(author, post))
        val output = generator.generateFileSpec(EntityGenerationSpec.from(author)).toString()

        assert(output.contains("All posts authored by this user")) {
            "Should emit edge comment as KDoc\n$output"
        }
    }

    @Test
    fun `no KDoc when field has no comment`() {
        val car = Car()
        EntSchema.resolveEdges(listOf(car, User()))
        val output = generator.generateFileSpec(EntityGenerationSpec.from(car)).toString()

        // Car.model has no comment — should not have any KDoc markers
        val modelLine = output.lines().indexOfFirst { "val model:" in it }
        val prevLine = output.lines().getOrNull(modelLine - 1) ?: ""
        assert(!prevLine.contains("/**") && !prevLine.contains("*/")) {
            "Should not emit KDoc for uncommented fields\n$output"
        }
    }

    @Test
    fun `field comment appears in generated SCHEMA ColumnMetadata`() {
        class Commented : EntSchema("commenteds", clientName = "commenteds") {
            override val id = EntId.int()
            val name by string("name").comment("The user's display name")
        }
        val schema = Commented()
        EntSchema.resolveEdges(listOf(schema))
        val output = generator.generateFileSpec(EntityGenerationSpec.from(schema)).toString()

        assert(output.contains("""comment = "The user's display name"""")) {
            "ColumnMetadata should carry field comment\n$output"
        }
    }

    @Test
    fun `edge comment appears in generated SCHEMA EdgeMetadata`() {
        val target = EdgeCommentTargetSchema()
        val source = EdgeCommentSourceSchema()
        EntSchema.resolveEdges(listOf(source, target))
        val output = generator.generateFileSpec(EntityGenerationSpec.from(source)).toString()

        assert(output.contains("""comment = "The author of this post"""")) {
            "EdgeMetadata should carry edge comment\n$output"
        }
    }

    @Test
    fun `no comment field in ColumnMetadata when field has no comment`() {
        val car = Car()
        EntSchema.resolveEdges(listOf(car, User()))
        val output = generator.generateFileSpec(EntityGenerationSpec.from(car)).toString()

        // ColumnMetadata for "model" should not have a comment parameter
        val schemaBlock = output.substringAfter("SCHEMA")
        val modelMeta = schemaBlock.substringAfter("""name = "model"""").substringBefore("),")
        assert(!modelMeta.contains("comment =")) {
            "ColumnMetadata should omit comment when not set\n$output"
        }
    }

    @Test
    fun `bytes fields use the shared value type and normal data-class equality`() {
        val blob = BlobSchema()
        EntSchema.resolveEdges(listOf(blob))
        val output = generator.generateFileSpec(EntityGenerationSpec.from(blob)).toString()

        assert(output.contains("import entkt.types.Bytes")) { output }
        assert(output.contains("val payload: Bytes")) { output }
        assert(output.contains("val thumb: Bytes?")) { output }
        assert(!output.contains("override fun equals")) { "Bytes owns content equality\n$output" }
        assert(!output.contains("override fun hashCode")) { "Bytes owns content hashing\n$output" }
    }

    @Test
    fun `entities without bytes fields keep data-class equality`() {
        val car = Car()
        EntSchema.resolveEdges(listOf(car, User()))
        val output = generator.generateFileSpec(EntityGenerationSpec.from(car)).toString()

        assert(!output.contains("override fun equals")) { "Should not override equals\n$output" }
        assert(!output.contains("override fun hashCode")) { "Should not override hashCode\n$output" }
    }
}

// Appended by the ent-explorer prerequisite: `.sensitive()` must reach the
// generated runtime ColumnMetadata so display surfaces (generated toString,
// the ent explorer) can redact from metadata alone.
class SensitiveColumnMetadataTest {
    private class Vault : entkt.schema.EntSchema("vaults", clientName = "vaults") {
        override val id = entkt.schema.EntId.long()
        val name by string("name")
        val secret by string("secret").sensitive()
    }

    @kotlin.test.Test
    fun `sensitive fields are stamped into the SCHEMA literal, non-sensitive are not`() {
        val s = Vault()
        EntSchema.resolveEdges(listOf(s))
        val entity = EntGenerator("com.example.ent", TEST_VIEWER_TYPE)
            .generateFileSpecs(listOf(s))
            .first { it.name == "Vault" }
            .toString()
            .replace("\\s+".toRegex(), " ")
        kotlin.test.assertTrue(
            """ColumnMetadata(name = "secret", fieldType = FieldType.STRING, isNullable = false, isPrimaryKey = false, hasUniqueIndex = false, isSensitive = true)""" in entity,
            entity,
        )
        kotlin.test.assertTrue(
            """ColumnMetadata(name = "name", fieldType = FieldType.STRING, isNullable = false, isPrimaryKey = false, hasUniqueIndex = false)""" in entity,
            entity,
        )
    }
}
