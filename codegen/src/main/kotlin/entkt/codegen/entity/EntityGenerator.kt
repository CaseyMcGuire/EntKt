package entkt.codegen.entity

import entkt.codegen.GeneratedClassNames
import entkt.codegen.apiName
import com.squareup.kotlinpoet.ClassName
import com.squareup.kotlinpoet.CodeBlock
import com.squareup.kotlinpoet.FileSpec
import com.squareup.kotlinpoet.FunSpec
import com.squareup.kotlinpoet.KModifier
import com.squareup.kotlinpoet.MemberName
import com.squareup.kotlinpoet.ParameterizedTypeName.Companion.parameterizedBy
import com.squareup.kotlinpoet.PropertySpec
import com.squareup.kotlinpoet.STRING
import com.squareup.kotlinpoet.TypeName
import com.squareup.kotlinpoet.TypeSpec
import com.squareup.kotlinpoet.asClassName
import com.squareup.kotlinpoet.asTypeName
import com.squareup.kotlinpoet.joinToCode
import entkt.codegen.columnName
import entkt.codegen.entityName
import entkt.codegen.kotlinpoet.annotation
import entkt.codegen.kotlinpoet.classType
import entkt.codegen.kotlinpoet.codeBlock
import entkt.codegen.kotlinpoet.companionObject
import entkt.codegen.kotlinpoet.constructor
import entkt.codegen.kotlinpoet.function
import entkt.codegen.kotlinpoet.kotlinFile
import entkt.codegen.kotlinpoet.parameter
import entkt.codegen.kotlinpoet.primaryConstructor
import entkt.codegen.kotlinpoet.property
import entkt.codegen.metadata.ColumnDescriptor
import entkt.codegen.metadata.ENTITY_SCHEMA
import entkt.codegen.metadata.EdgeForeignKey
import entkt.codegen.metadata.EdgeGenerationSpec
import entkt.codegen.metadata.EdgeJoin
import entkt.codegen.metadata.EntityGenerationSpec
import entkt.codegen.metadata.FIELD_TYPE
import entkt.codegen.metadata.resolvedTypeName
import entkt.codegen.metadata.toTypeName
import entkt.runtime.driver.JsonMapperIds
import entkt.runtime.driver.RequiredOneConstraint
import entkt.schema.ColumnStorage
import entkt.schema.Edge
import entkt.schema.EdgeKind
import entkt.schema.EntSchema
import entkt.schema.Field
import entkt.schema.FieldType
import entkt.schema.Index
import kotlin.reflect.KClass
import kotlin.reflect.KType

internal class EntityGenerator(
    private val packageName: String,
    /**
     * Which JSON mapper the generated metadata targets. Stamped into every
     * JSON column's `JsonColumnMetadata.mapperId`; kotlinx additionally emits
     * the statically-resolved serializer expression.
     */
    private val jsonMapper: String = entkt.runtime.driver.JsonMapperIds.KOTLINX,
) {
    companion object {
        private val EDGE_REF = ClassName("entkt.query", "EdgeRef")
        private val EDGE_STATE = ClassName("entkt.runtime.query", "EdgeState")
        private val ENT_ENTITY = ClassName("entkt.runtime.entity", "EntEntity")
        private val ENTKT_INTERNAL = ClassName("entkt.query", "EntktInternal")
        private val NOOP_DRIVER = ClassName("entkt.runtime.driver", "NoopDriver")
        private val ANY_NULLABLE = Any::class.asTypeName().copy(nullable = true)
        private val ROW_TYPE = ClassName("kotlin.collections", "Map")
            .parameterizedBy(STRING, ANY_NULLABLE)
        private val COLUMN_METADATA = ClassName("entkt.runtime.driver", "ColumnMetadata")
        private val EDGE_METADATA = ClassName("entkt.runtime.driver", "EdgeMetadata")
        private val EDGE_METADATA_DIRECT = EDGE_METADATA.nestedClass("Direct")
        private val EDGE_METADATA_JUNCTION = EDGE_METADATA.nestedClass("Junction")
        private val INDEX_METADATA = ClassName("entkt.runtime.driver", "IndexMetadata")
        private val FOREIGN_KEY_REF = ClassName("entkt.runtime.driver", "ForeignKeyRef")
        private val REQUIRED_ONE_CONSTRAINT = ClassName("entkt.runtime.driver", "RequiredOneConstraint")
        private val ID_STRATEGY = ClassName("entkt.runtime.driver", "IdStrategy")
        private val ON_DELETE = ClassName("entkt.schema", "OnDelete")
        private val ON_UPDATE = ClassName("entkt.schema", "OnUpdate")
        private val COLUMN_STORAGE_NATIVE = ClassName("entkt.schema", "ColumnStorage").nestedClass("Native")
        private val JSON_COLUMN_METADATA = ClassName("entkt.runtime.driver", "JsonColumnMetadata")
        private val JSON_MAPPER_IDS = ClassName("entkt.runtime.driver", "JsonMapperIds")
        private val TYPE_OF = MemberName("kotlin.reflect", "typeOf")

        /** kotlinx.serialization.builtins: collection factories + primitive `serializer()` extensions. */
        private const val SERIALIZATION_BUILTINS = "kotlinx.serialization.builtins"

        /**
         * Classifiers whose serializer comes from a `kotlinx.serialization.builtins`
         * factory function (`ListSerializer(elementSerializer)`) rather than a
         * generated companion `serializer(...)`.
         */
        private val BUILTIN_SERIALIZER_FACTORIES = mapOf(
            "kotlin.Array" to "ArraySerializer",
            "kotlin.collections.List" to "ListSerializer",
            "kotlin.collections.Set" to "SetSerializer",
            "kotlin.collections.Map" to "MapSerializer",
            "kotlin.collections.Map.Entry" to "MapEntrySerializer",
            "kotlin.Pair" to "PairSerializer",
            "kotlin.Triple" to "TripleSerializer",
        )

        /** Built-in serializers exposed as top-level, no-argument factory functions. */
        private val BUILTIN_NO_ARG_SERIALIZER_FACTORIES = mapOf(
            "kotlin.BooleanArray" to "BooleanArraySerializer",
            "kotlin.ByteArray" to "ByteArraySerializer",
            "kotlin.CharArray" to "CharArraySerializer",
            "kotlin.DoubleArray" to "DoubleArraySerializer",
            "kotlin.FloatArray" to "FloatArraySerializer",
            "kotlin.IntArray" to "IntArraySerializer",
            "kotlin.LongArray" to "LongArraySerializer",
            "kotlin.ShortArray" to "ShortArraySerializer",
            "kotlin.UByteArray" to "UByteArraySerializer",
            "kotlin.UIntArray" to "UIntArraySerializer",
            "kotlin.ULongArray" to "ULongArraySerializer",
            "kotlin.UShortArray" to "UShortArraySerializer",
        )

        /**
         * Classifiers whose `serializer()` is a `kotlinx.serialization.builtins`
         * extension on the companion (`String.serializer()`) and therefore needs an
         * import — unlike the generated companion `serializer()` of a `@Serializable`
         * class, which resolves without one.
         */
        private val BUILTIN_COMPANION_SERIALIZERS = setOf(
            "kotlin.String", "kotlin.Char", "kotlin.Boolean",
            "kotlin.Byte", "kotlin.Short", "kotlin.Int", "kotlin.Long",
            "kotlin.Float", "kotlin.Double", "kotlin.UByte", "kotlin.UShort",
            "kotlin.UInt", "kotlin.ULong", "kotlin.Unit", "kotlin.time.Duration",
            "kotlin.time.Instant", "kotlin.uuid.Uuid",
        )

        private val EXPERIMENTAL_SERIALIZATION_API =
            ClassName("kotlinx.serialization", "ExperimentalSerializationApi")
        private val EXPERIMENTAL_UNSIGNED_TYPES = ClassName("kotlin", "ExperimentalUnsignedTypes")
        private val EXPERIMENTAL_TIME = ClassName("kotlin.time", "ExperimentalTime")
        private val EXPERIMENTAL_UUID_API = ClassName("kotlin.uuid", "ExperimentalUuidApi")
    }

    private val classNames = GeneratedClassNames(packageName)

    fun generateFileSpec(entitySpec: EntityGenerationSpec): FileSpec {
        val schema = entitySpec.schema
        val entityName = entitySpec.entityName
        val className = entityName
        val idField = buildIdProperty(schema)
        // Backing FK columns flow through `edgeForeignKeys` so the relationship's
        // nullability and unique flags drive the generated property, not
        // the scalar field declaration.
        val allFields = entitySpec.nonForeignKeyFields
        val edgeForeignKeys = entitySpec.edgeForeignKeys

        val entityClass = classNames.entity(entityName)
        val columnRefs = buildList {
            add(buildIdColumnRef(schema, entityClass))
            addAll(allFields.map { buildFieldColumnRef(it, entityClass) })
            addAll(edgeForeignKeys.map { buildEdgeColumnRef(it, entityClass) })
        }
        // Edge refs are emitted for *every* declared edge — including
        // non-unique to-many edges that don't get a synthetic FK column.
        // The runtime uses these to lower has/exists predicates.
        val edgeRefs = schema.edges()
            .map { edge -> buildEdgeRef(edge, entityClass) }
        val tableName = schema.tableName
        val tableProperty = property("TABLE", STRING) { initializer("%S", tableName) }
        val schemaProperty = property("SCHEMA", ENTITY_SCHEMA) {
            initializer(buildEntitySchemaCodeBlock(entitySpec))
        }
        val fromRowFn = buildFromRowFunction(entityClass, entitySpec)

        val edgeDescriptors = schema.edges().map { edge ->
            val targetClass = classNames.entity(edge.target.entityName)
            EdgeDescriptor(edge.apiName, targetClass, edge.kind is EdgeKind.BelongsTo || edge.kind is EdgeKind.HasOne, edge.comment)
        }
        val edgesClass = if (edgeDescriptors.isNotEmpty()) buildEdgesClass(edgeDescriptors) else null
        val edgesClassName = entityClass.nestedClass("Edges")

        val typeSpec = classType(className) {
            addModifiers(KModifier.DATA)
            addSuperinterface(entEntityIdContract(schema.id.type))
            primaryConstructor(
                buildConstructor(idField, allFields, edgeForeignKeys, edgesClass?.let { edgesClassName }),
            )
            addProperty(idField)
            addProperties(allFields.map { buildProperty(it) })
            addProperties(edgeForeignKeys.map { buildEdgeProperty(it) })
            if (edgesClass != null) {
                property("edges", edgesClassName) { initializer("edges") }
                addType(edgesClass)
            }
            companionObject {
                addProperty(tableProperty)
                addProperty(schemaProperty)
                addProperties(columnRefs)
                addProperties(edgeRefs)
                addFunction(fromRowFn)
            }
        }.redactSensitiveFieldsInToString(schema)

        val serializerOptIns = if (jsonMapper == JsonMapperIds.KOTLINX) {
            allFields.asSequence()
                .filter { it.type == FieldType.JSON }
                .mapNotNull { it.jsonType }
                .flatMap { kotlinxJsonSerializerOptIns(it).asSequence() }
                .distinct()
                .sortedBy { it.canonicalName }
                .toList()
        } else emptyList()

        return kotlinFile(packageName, className) {
            addAnnotation(annotation(ClassName("kotlin", "OptIn")) {
                useSiteTarget(com.squareup.kotlinpoet.AnnotationSpec.UseSiteTarget.FILE)
                addMember("%T::class", ENTKT_INTERNAL)
                serializerOptIns.forEach { addMember("%T::class", it) }
            })
            addType(typeSpec)
        }
    }

    /**
     * Emit a `fromRow(row: Map<String, Any?>): Entity` on the companion.
     * The driver hands back typed values (`Instant`, `UUID`, ...), so
     * this is almost entirely unchecked casts — the driver's per-column
     * metadata is the authority. Null columns for non-nullable fields
     * are a driver/schema bug and will surface as a ClassCastException,
     * which is more useful than a silent null-coalesce.
     */
    private fun buildFromRowFunction(
        entityClass: ClassName,
        entitySpec: EntityGenerationSpec,
    ): FunSpec {
        val allFields = entitySpec.nonForeignKeyFields
        val edgeForeignKeys = entitySpec.edgeForeignKeys
        val idType = entitySpec.schema.id.type.toTypeName()

        val body = codeBlock {
            add("return %T(\n", entityClass)
            add("  id = row[%S] as %T,\n", "id", idType)

            for (field in allFields) {
                val prop = field.apiName
                val col = field.columnName
                val nullable = field.nullable
                if (field.type == FieldType.ENUM) {
                    val enumType = field.resolvedTypeName()
                    if (nullable) {
                        add(
                            "  %L = (row[%S] as %T?)?.let { %T.valueOf(it) },\n",
                            prop, col, String::class, enumType,
                        )
                    } else {
                        add(
                            "  %L = %T.valueOf(row[%S] as %T),\n",
                            prop, enumType, col, String::class,
                        )
                    }
                } else {
                    // Driver values are already decoded; materialization is a cast.
                    val target = field.resolvedTypeName().copy(nullable = nullable)
                    add("  %L = row[%S] as %T,\n", prop, col, target)
                }
            }

            for (foreignKey in edgeForeignKeys) {
                val target = foreignKey.idType.toTypeName().copy(nullable = !foreignKey.required)
                add("  %L = row[%S] as %T,\n", foreignKey.propertyName, foreignKey.columnName, target)
            }

            add(")")
        }

        return function("fromRow", entityClass) {
            parameter("row", ROW_TYPE)
            addCode(body)
            // Parameterized JSON types require an erased cast after driver decoding.
            if (allFields.any { it.type == FieldType.JSON && it.jsonType?.arguments?.isNotEmpty() == true }) {
                addAnnotation(annotation(Suppress::class.asClassName()) {
                    addMember("%S", "UNCHECKED_CAST")
                })
            }
        }
    }

    private fun buildConstructor(
        idProperty: PropertySpec,
        fields: List<Field>,
        edgeForeignKeys: List<EdgeForeignKey>,
        edgesClassName: ClassName? = null,
    ): FunSpec {
        return constructor {
            parameter(idProperty.name, idProperty.type)
            for (field in fields) {
                val typeName = field.resolvedTypeName().copy(nullable = field.nullable)
                parameter(field.apiName, typeName) {
                    if (field.nullable) defaultValue("null")
                }
            }
            for (foreignKey in edgeForeignKeys) {
                val typeName = foreignKey.idType.toTypeName().copy(nullable = !foreignKey.required)
                parameter(foreignKey.propertyName, typeName) {
                    if (!foreignKey.required) defaultValue("null")
                }
            }
            if (edgesClassName != null) {
                parameter("edges", edgesClassName) { defaultValue("%T()", edgesClassName) }
            }
        }
    }

    private fun buildIdProperty(schema: EntSchema): PropertySpec {
        val idType = schema.id.type.toTypeName()
        return property("id", idType) {
            addModifiers(KModifier.OVERRIDE)
            initializer("id")
        }
    }

    private fun entEntityIdContract(type: FieldType): ClassName = when (type) {
        FieldType.INT -> ENT_ENTITY.nestedClass("IntId")
        FieldType.LONG -> ENT_ENTITY.nestedClass("LongId")
        FieldType.UUID -> ENT_ENTITY.nestedClass("UuidId")
        FieldType.STRING -> ENT_ENTITY.nestedClass("StringId")
        else -> error("unsupported entity id type: $type")
    }

    private fun buildProperty(field: Field): PropertySpec {
        val typeName = field.resolvedTypeName().let {
            if (field.nullable) it.copy(nullable = true) else it
        }
        val propertyName = field.apiName
        return property(propertyName, typeName) {
            initializer(propertyName)
            field.comment?.let { addKdoc("%L", it) }
        }
    }

    private fun buildEdgeProperty(foreignKey: EdgeForeignKey): PropertySpec {
        val typeName = foreignKey.idType.toTypeName().copy(nullable = !foreignKey.required)
        return property(foreignKey.propertyName, typeName) {
            initializer(foreignKey.propertyName)
            foreignKey.comment?.let { addKdoc("%L", it) }
        }
    }

    /**
     * Companion column ref for the entity's id column. Surfaced so
     * callers can write `where(Foo.id eq someId)` when they need to
     * compose an id filter into a query — e.g. to chain a forward
     * M2M traversal off a single known entity. The id column is
     * always non-null and named "id"; type follows the schema's
     * `id` declaration.
     */
    private fun buildIdColumnRef(schema: EntSchema, entityClass: ClassName): PropertySpec {
        val idType = schema.id.type
        val columnType = columnClassFor(idType, nullable = false, entityClass)
        return property("id", columnType) { initializer("%T(%S)", columnType, "id") }
    }

    private fun buildFieldColumnRef(field: Field, entityClass: ClassName): PropertySpec {
        val propertyName = field.apiName
        val nullable = field.nullable
        if (field.type == FieldType.ENUM) {
            // EnumColumn carries a `fromName` decoder so it can be an aggregate
            // group key (the driver returns the stored `.name` String, which the
            // grouped terminal maps back to the enum via this lambda).
            val enumTypeName = field.resolvedTypeName()
            val cls = if (nullable) ClassName("entkt.query", "NullableEnumColumn")
            else ClassName("entkt.query", "EnumColumn")
            val columnType = cls.parameterizedBy(entityClass, enumTypeName)
            return property(propertyName, columnType) {
                initializer("%T(%S) { %T.valueOf(it) }", columnType, field.columnName, enumTypeName)
            }
        }
        val columnType = if (field.type == FieldType.JSON) {
            // Narrow JSON column ref: JsonColumn<E, T> (null checks only).
            val jsonTypeName = field.resolvedTypeName()
            val cls = if (nullable) ClassName("entkt.query", "NullableJsonColumn")
            else ClassName("entkt.query", "JsonColumn")
            cls.parameterizedBy(entityClass, jsonTypeName)
        } else {
            columnClassFor(field.type, nullable, entityClass)
        }
        return property(propertyName, columnType) {
            initializer("%T(%S)", columnType, field.columnName)
        }
    }

    private fun buildEdgeColumnRef(foreignKey: EdgeForeignKey, entityClass: ClassName): PropertySpec {
        val nullable = !foreignKey.required
        val columnType = columnClassFor(foreignKey.idType, nullable, entityClass)
        return property(foreignKey.propertyName, columnType) {
            initializer("%T(%S)", columnType, foreignKey.columnName)
        }
    }

    private fun columnClassFor(type: FieldType, nullable: Boolean, entityClass: ClassName): TypeName {
        return when (type) {
            FieldType.STRING -> {
                val cls = if (nullable) ClassName("entkt.query", "NullableStringColumn")
                else ClassName("entkt.query", "StringColumn")
                cls.parameterizedBy(entityClass)
            }
            FieldType.INT,
            FieldType.LONG -> {
                // Integral numeric → sum returns Long?; also comparable (min/max) and groupable.
                val cls = if (nullable) ClassName("entkt.query", "NullableIntegralColumn")
                else ClassName("entkt.query", "IntegralColumn")
                cls.parameterizedBy(entityClass, type.toTypeName())
            }
            FieldType.FLOAT,
            FieldType.DOUBLE -> {
                // Floating numeric → sum returns Double?; also comparable and groupable.
                val cls = if (nullable) ClassName("entkt.query", "NullableFloatingColumn")
                else ClassName("entkt.query", "FloatingColumn")
                cls.parameterizedBy(entityClass, type.toTypeName())
            }
            FieldType.INSTANT,
            FieldType.DATE -> {
                val cls = if (nullable) ClassName("entkt.query", "NullableComparableColumn")
                else ClassName("entkt.query", "ComparableColumn")
                cls.parameterizedBy(entityClass, type.toTypeName())
            }
            FieldType.UUID -> {
                // Ordered but not comparable: sorts, ranges and groups, not for min/max/sum/avg.
                val cls = if (nullable) ClassName("entkt.query", "NullableOrderedColumn")
                else ClassName("entkt.query", "OrderedColumn")
                cls.parameterizedBy(entityClass, type.toTypeName())
            }
            FieldType.BOOL -> {
                // Groupable but not ordered: usable as a group key, not for sorting, ranges or min/max/sum/avg.
                val cls = if (nullable) ClassName("entkt.query", "NullableGroupableScalarColumn")
                else ClassName("entkt.query", "GroupableScalarColumn")
                cls.parameterizedBy(entityClass, type.toTypeName())
            }
            FieldType.BYTES,
            FieldType.ENUM -> {
                // BYTES is neither groupable nor comparable. (ENUM field refs are
                // built in buildFieldColumnRef; ENUM only reaches here for the rare
                // case of an enum-typed id/FK column.)
                val cls = if (nullable) ClassName("entkt.query", "NullableColumn")
                else ClassName("entkt.query", "Column")
                cls.parameterizedBy(entityClass, type.toTypeName())
            }
            FieldType.PGVECTOR -> {
                val cls = if (nullable) ClassName("entkt.query", "NullableColumn")
                else ClassName("entkt.query", "Column")
                cls.parameterizedBy(entityClass, type.toTypeName())
            }
            // JSON: a narrow JsonColumn<E, T> (null checks only, no scalar helpers),
            // built in buildColumnRef from Field.jsonType — never via this map.
            FieldType.JSON -> error("JSON column type is resolved from jsonType in buildColumnRef")
        }
    }

    private fun buildEdgeRef(
        edge: Edge,
        sourceEntity: ClassName,
    ): PropertySpec {
        val targetName = edge.target.entityName
        val targetEntity = classNames.entity(targetName)
        val targetScope = classNames.queryScope(targetName)
        val edgeRefType = EDGE_REF.parameterizedBy(sourceEntity, targetEntity, targetScope)
        val propertyName = edge.apiName
        // Edge predicates accumulate in a configuration-only scope. No query
        // execution methods are present, and construction needs no real driver.
        //
        // The EdgeRef constructor is `@EntktInternal`; the surrounding
        // FileSpec carries `@file:OptIn(EntktInternal::class)` so the
        // call site compiles without a per-call opt-in.
        return property(propertyName, edgeRefType) {
            initializer("%T(%S) { %T(%T) }", EDGE_REF, edge.name, targetScope, NOOP_DRIVER)
        }
    }

    /**
     * Build the inner `Edges` data class for an entity. Every property is
     * an `EdgeState` defaulting to `Unloaded`: to-one edges wrap a nullable
     * target (`EdgeState<Target?>` — always nullable inside `Loaded`, even
     * for a required FK, because eager predicates, interceptors, or bounds
     * can exclude the target); to-many edges wrap a non-null list
     * (`EdgeState<List<Target>>`).
     */
    private fun buildEdgesClass(edges: List<EdgeDescriptor>): TypeSpec {
        val edgeProperties = edges.map { edge ->
            val type = if (edge.toOne) {
                EDGE_STATE.parameterizedBy(edge.targetClass.copy(nullable = true))
            } else {
                EDGE_STATE.parameterizedBy(List::class.asClassName().parameterizedBy(edge.targetClass))
            }
            edge to type
        }
        return classType("Edges") {
            addModifiers(KModifier.DATA)
            primaryConstructor {
                for ((edge, type) in edgeProperties) {
                    parameter(edge.apiName, type) { defaultValue("%T.Unloaded", EDGE_STATE) }
                }
            }
            for ((edge, type) in edgeProperties) {
                property(edge.apiName, type) {
                    initializer(edge.apiName)
                    edge.comment?.let { addKdoc("%L", it) }
                }
            }
        }
    }

    /**
     * Builds the `EntitySchema(...)` literal that becomes the entity's `SCHEMA` constant. It is
     * written out from [entitySpec], so the runtime needs no introspection.
     */
    private fun buildEntitySchemaCodeBlock(entitySpec: EntityGenerationSpec): CodeBlock {
        val schema = entitySpec.schema
        val requiredOneConstraints = entitySpec.requiredOneConstraints

        return codeBlock {
            add("%T(\n", ENTITY_SCHEMA)
            add("  tableName = %S,\n", schema.tableName)
            add("  idColumnName = %S,\n", "id")
            add("  idStrategy = %T.%L,\n", ID_STRATEGY, entitySpec.idStrategy.name)
            add("  columns = %L,\n", buildColumnMetadataListCodeBlock(entitySpec.columns))
            add("  edgeNameToEdgeMetadata = %L,\n", buildEdgeMetadataMapCodeBlock(entitySpec.edges))
            add("  indexes = %L,\n", buildIndexMetadataListCodeBlock(schema.indexes()))
            if (requiredOneConstraints.isNotEmpty()) {
                add("  requiredOneConstraints = %L,\n", buildRequiredOneConstraintListCodeBlock(requiredOneConstraints))
            }
            if (schema.comment != null) {
                add("  comment = %S,\n", schema.comment)
            }
            add(")")
        }
    }

    /** Builds the `columns` list literal, one `ColumnMetadata(...)` to a line. */
    private fun buildColumnMetadataListCodeBlock(columns: List<ColumnDescriptor>): CodeBlock {
        return codeBlock {
            add("listOf(\n")
            for (column in columns) {
                add("  %L,\n", buildColumnMetadataCodeBlock(column))
            }
            add(")")
        }
    }

    /**
     * Builds one `ColumnMetadata(...)` literal. It leaves out `defaultValue`: only the migration path
     * reads that, from the `ColumnMetadata` that `buildEntitySchemas` builds, and the generated
     * `create()` applies defaults from the field itself.
     */
    private fun buildColumnMetadataCodeBlock(column: ColumnDescriptor): CodeBlock {
        val references = column.references
        val storage = column.storage
        val jsonType = column.jsonType

        return codeBlock {
            add(
                "%T(name = %S, fieldType = %T.%L, isNullable = %L, isPrimaryKey = %L, hasUniqueIndex = %L",
                COLUMN_METADATA, column.name, FIELD_TYPE, column.type.name,
                column.nullable, column.primaryKey, column.unique,
            )
            if (references != null) {
                add(", foreignKey = %L", buildForeignKeyRefCodeBlock(column, references))
            }
            if (column.comment != null) {
                add(", comment = %S", column.comment)
            }
            if (column.sensitive) {
                add(", isSensitive = true")
            }
            if (storage is ColumnStorage.Native) {
                add(", storage = %L", buildNativeStorageCodeBlock(storage))
            }
            if (jsonType != null) {
                add(", jsonMetadata = %L", buildJsonColumnMetadataCodeBlock(column.name, jsonType))
            }
            add(")")
        }
    }

    /** Builds the `ForeignKeyRef(...)` literal of a column that references another table. */
    private fun buildForeignKeyRefCodeBlock(column: ColumnDescriptor, references: Pair<String, String>): CodeBlock {
        val (targetTableName, targetColumnName) = references

        return codeBlock {
            add("%T(targetTableName = %S, targetColumnName = %S", FOREIGN_KEY_REF, targetTableName, targetColumnName)
            if (column.onDelete != null) {
                add(", onDelete = %T.%L", ON_DELETE, column.onDelete.name)
            }
            if (column.onUpdate != null) {
                add(", onUpdate = %T.%L", ON_UPDATE, column.onUpdate.name)
            }
            if (column.constraintName != null) {
                add(", constraintName = %S", column.constraintName)
            }
            add(")")
        }
    }

    /** Builds the `ColumnStorage.Native(...)` literal of a column with native storage. */
    private fun buildNativeStorageCodeBlock(storage: ColumnStorage.Native): CodeBlock {
        val requiredExtension = storage.requiredExtension
        val requiredExtensionCodeBlock = if (requiredExtension != null) {
            CodeBlock.of("%S", requiredExtension)
        } else {
            CodeBlock.of("null")
        }

        return CodeBlock.of(
            "%T(dialect = %S, typeName = %S, sqlType = %S, codec = %S, requiredExtension = %L, dimensions = %L)",
            COLUMN_STORAGE_NATIVE, storage.dialect, storage.typeName, storage.sqlType,
            storage.codec, requiredExtensionCodeBlock, storage.dimensions,
        )
    }

    /**
     * Builds the `JsonColumnMetadata(...)` literal of a JSON column. `kotlinClass` is the raw class
     * (`List::class` for `List<Rect>`) that the driver checks a written value against, `kotlinType`
     * keeps the type arguments for mappers that build from them, and `kotlinTypeName` is for
     * diagnostics. Only the kotlinx mapper gets a serializer expression: its statically resolved
     * references make a type without kotlinx support fail at compile time, and other mappers must
     * not reference symbols the serialization plugin would have generated.
     */
    private fun buildJsonColumnMetadataCodeBlock(columnName: String, jsonType: KType): CodeBlock {
        val rawClass = jsonType.classifier as? KClass<*>
            ?: error("JSON column '$columnName': type '$jsonType' is not a concrete class")

        return codeBlock {
            add(
                "%T(kotlinClass = %T::class, kotlinType = %M<%T>(), kotlinTypeName = %S, mapperId = %L",
                JSON_COLUMN_METADATA,
                rawClass.asClassName(),
                TYPE_OF,
                jsonType.asTypeName(),
                jsonType.toString(),
                jsonMapperExpr(jsonMapper),
            )
            if (jsonMapper == JsonMapperIds.KOTLINX) {
                add(", kotlinxSerializer = %L", jsonSerializerCodeBlock(columnName, jsonType))
            }
            add(")")
        }
    }

    /** Builds the `edgeNameToEdgeMetadata` map literal. An edge that has no join gets no entry. */
    private fun buildEdgeMetadataMapCodeBlock(edges: List<EdgeGenerationSpec>): CodeBlock {
        val entryCodeBlocks = mutableListOf<CodeBlock>()
        for (edge in edges) {
            val join = edge.join ?: continue
            entryCodeBlocks.add(CodeBlock.of("  %S to %L,\n", edge.name, buildEdgeMetadataCodeBlock(edge, join)))
        }

        if (entryCodeBlocks.isEmpty()) {
            return CodeBlock.of("emptyMap()")
        }

        return codeBlock {
            add("mapOf(\n")
            for (entryCodeBlock in entryCodeBlocks) {
                add(entryCodeBlock)
            }
            add(")")
        }
    }

    /** Builds the `EdgeMetadata.Direct(...)` or `EdgeMetadata.Junction(...)` literal of an edge. */
    private fun buildEdgeMetadataCodeBlock(edge: EdgeGenerationSpec, join: EdgeJoin): CodeBlock {
        val comment = edge.edge.comment
        val edgeMetadataClass = when (join) {
            is EdgeJoin.Direct -> EDGE_METADATA_DIRECT
            is EdgeJoin.Junction -> EDGE_METADATA_JUNCTION
        }

        return codeBlock {
            add(
                "%T(targetTableName = %S, sourceColumnName = %S, targetColumnName = %S",
                edgeMetadataClass, edge.edge.target.tableName, join.sourceColumn, join.targetColumn,
            )
            if (join is EdgeJoin.Junction) {
                add(
                    ", junctionTableName = %S, junctionSourceColumnName = %S, junctionTargetColumnName = %S",
                    join.junctionTable, join.junctionSourceColumn, join.junctionTargetColumn,
                )
            }
            if (comment != null) {
                add(", comment = %S", comment)
            }
            add(")")
        }
    }

    /** Builds the `indexes` list literal, one `IndexMetadata(...)` to a line. */
    private fun buildIndexMetadataListCodeBlock(indexes: List<Index>): CodeBlock {
        if (indexes.isEmpty()) {
            return CodeBlock.of("emptyList()")
        }

        return codeBlock {
            add("listOf(\n")
            for (index in indexes) {
                add("  %L,\n", buildIndexMetadataCodeBlock(index))
            }
            add(")")
        }
    }

    /** Builds one `IndexMetadata(...)` literal. */
    private fun buildIndexMetadataCodeBlock(index: Index): CodeBlock {
        val columnNameLiterals = index.fields.joinToString(", ") { columnName -> "\"$columnName\"" }
        val operatorClasses = index.opclasses
        val storageParameterNameToValue = index.with

        return codeBlock {
            add(
                "%T(columnNames = listOf(%L), isUnique = %L, name = %S",
                INDEX_METADATA, columnNameLiterals, index.unique, index.name,
            )
            if (index.where != null) {
                add(", whereClause = %S", index.where)
            }
            if (index.using != null) {
                add(", accessMethod = %S", index.using)
            }
            if (operatorClasses != null) {
                val operatorClassLiterals = operatorClasses.joinToString(", ") { operatorClass -> "\"$operatorClass\"" }
                add(", operatorClasses = listOf(%L)", operatorClassLiterals)
            }
            if (storageParameterNameToValue != null) {
                val entryLiterals = storageParameterNameToValue.entries.joinToString(", ") { entry ->
                    "\"${entry.key}\" to \"${entry.value}\""
                }
                add(", storageParameterNameToValue = mapOf(%L)", entryLiterals)
            }
            add(")")
        }
    }

    /** Builds the `requiredOneConstraints` list literal, indented as an argument of `EntitySchema(...)`. */
    private fun buildRequiredOneConstraintListCodeBlock(constraints: List<RequiredOneConstraint>): CodeBlock {
        return codeBlock {
            add("listOf(\n")
            for (constraint in constraints) {
                add(
                    "    %T(edgeName = %S, targetTableName = %S, targetColumnName = %S),\n",
                    REQUIRED_ONE_CONSTRAINT,
                    constraint.edgeName,
                    constraint.targetTableName,
                    constraint.targetColumnName,
                )
            }
            add("  )")
        }
    }

    /**
     * Emission for a JSON column's `mapper` field: the shared constant for the
     * built-in ids, a plain string literal for third-party codec ids (codegen
     * is deliberately open to unknown ids — a typo'd one is caught by the
     * driver's register() cross-check, never a silent fallback).
     */
    private fun jsonMapperExpr(jsonMapper: String): CodeBlock = when (jsonMapper) {
        JsonMapperIds.KOTLINX -> CodeBlock.of("%T.KOTLINX", JSON_MAPPER_IDS)
        JsonMapperIds.JACKSON -> CodeBlock.of("%T.JACKSON", JSON_MAPPER_IDS)
        else -> CodeBlock.of("%S", jsonMapper)
    }

    /**
     * Build the kotlinx serializer expression for a JSON field's [KType],
     * recursing into type arguments: `Meta.serializer()`,
     * `ListSerializer(Meta.serializer())`,
     * `MapSerializer(String.serializer(), Meta.serializer().nullable)`,
     * `ByteArraySerializer()`, or a generic `@Serializable` user class's
     * `Box.serializer(Int.serializer())`.
     *
     * Every leaf references a statically-resolved serializer, which keeps the
     * typed-JSON contract that a type without kotlinx serialization support fails
     * at consumer compile time (not as a late read failure) — and extends it to
     * each type argument. Enums used as arguments must themselves be
     * `@Serializable` so their companion `serializer()` is generated.
     */
    private fun jsonSerializerCodeBlock(fieldName: String, type: KType): CodeBlock {
        val klass = type.classifier as? KClass<*>
            ?: error("JSON field '$fieldName': type '$type' is not a concrete class")
        val qualifiedName = klass.qualifiedName
            ?: error("JSON field '$fieldName': class ${klass.simpleName} must have a qualified name")
        val argSerializers = type.arguments.map { arg ->
            val argType = arg.type
                ?: error("JSON field '$fieldName': type '$type' contains a star projection")
            jsonSerializerCodeBlock(fieldName, argType)
        }
        val factory = BUILTIN_SERIALIZER_FACTORIES[qualifiedName]
        val noArgFactory = BUILTIN_NO_ARG_SERIALIZER_FACTORIES[qualifiedName]
        val serializer = when {
            factory != null && argSerializers.isNotEmpty() ->
                CodeBlock.of("%M(%L)", MemberName(SERIALIZATION_BUILTINS, factory), argSerializers.joinToCode(", "))
            noArgFactory != null ->
                CodeBlock.of("%M()", MemberName(SERIALIZATION_BUILTINS, noArgFactory))
            qualifiedName in BUILTIN_COMPANION_SERIALIZERS ->
                CodeBlock.of("%T.%M()", klass.asClassName(), MemberName(SERIALIZATION_BUILTINS, "serializer"))
            else ->
                // Generated companion serializer. Generic @Serializable classes
                // take their type arguments' serializers as parameters.
                CodeBlock.of("%T.serializer(%L)", klass.asClassName(), argSerializers.joinToCode(", "))
        }
        return if (type.isMarkedNullable) {
            CodeBlock.of("%L.%M", serializer, MemberName(SERIALIZATION_BUILTINS, "nullable"))
        } else {
            serializer
        }
    }

    /** Opt-ins required by built-in serializer calls emitted for [type]. */
    private fun kotlinxJsonSerializerOptIns(type: KType): Set<ClassName> {
        val result = linkedSetOf<ClassName>()

        fun visit(current: KType) {
            val qualifiedName = (current.classifier as? KClass<*>)?.qualifiedName
            when (qualifiedName) {
                "kotlin.Array" -> result += EXPERIMENTAL_SERIALIZATION_API
                "kotlin.UByteArray", "kotlin.UIntArray", "kotlin.ULongArray", "kotlin.UShortArray" -> {
                    result += EXPERIMENTAL_SERIALIZATION_API
                    result += EXPERIMENTAL_UNSIGNED_TYPES
                }
                "kotlin.time.Instant" -> result += EXPERIMENTAL_TIME
                "kotlin.uuid.Uuid" -> result += EXPERIMENTAL_UUID_API
            }
            current.arguments.mapNotNull { it.type }.forEach(::visit)
        }

        visit(type)
        return result
    }

    /**
     * Describes one edge on a schema for the purpose of building the `Edges`
     * inner data class on the entity.
     */
    private data class EdgeDescriptor(
        /** The edge's Kotlin declaration name — the generated member name. */
        val apiName: String,
        val targetClass: ClassName,
        val toOne: Boolean,
        val comment: String? = null,
    )
}
