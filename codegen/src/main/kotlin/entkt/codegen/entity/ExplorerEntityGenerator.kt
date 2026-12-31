package entkt.codegen.entity

import entkt.codegen.GeneratedClassNames
import entkt.codegen.apiName
import com.squareup.kotlinpoet.ClassName
import com.squareup.kotlinpoet.CodeBlock
import com.squareup.kotlinpoet.FileSpec
import com.squareup.kotlinpoet.FunSpec
import com.squareup.kotlinpoet.KModifier
import com.squareup.kotlinpoet.ParameterizedTypeName.Companion.parameterizedBy
import com.squareup.kotlinpoet.PropertySpec
import com.squareup.kotlinpoet.TypeName
import com.squareup.kotlinpoet.asTypeName
import entkt.codegen.columnName
import entkt.codegen.kotlinpoet.codeBlock
import entkt.codegen.kotlinpoet.function
import entkt.codegen.kotlinpoet.kotlinFile
import entkt.codegen.kotlinpoet.objectType
import entkt.codegen.kotlinpoet.parameter
import entkt.codegen.kotlinpoet.property
import entkt.codegen.kotlinpoet.statement
import entkt.codegen.metadata.ColumnDescriptor
import entkt.codegen.metadata.EntityGenerationSpec
import entkt.codegen.metadata.FIELD_TYPE
import entkt.codegen.metadata.toTypeName
import entkt.schema.EdgeKind
import entkt.schema.EntSchema
import entkt.schema.FieldType

/**
 * Generates `${Entity}ExplorerEntity`, one entity's adapter for the Ent Explorer, when
 * `entkt { generateEntExplorer.set(true) }` is set. The adapter reads through the generated
 * repository, never the driver, so privacy rules and interceptors apply to the explorer too.
 */
internal class ExplorerEntityGenerator(
  private val packageName: String,
  private val viewer: ClassName,
) {
  companion object {
    private val REPOSITORY_EXPLORER_ENTITY = ClassName("entkt.explorer", "RepositoryEntExplorerEntity")
    private val ENTITY_READ_REPOSITORY = ClassName("entkt.runtime.repository", "EntityReadRepository")
    private val EXPLORER_COLUMN = ClassName("entkt.explorer", "EntExplorerColumn")
    private val EXPLORER_EDGE = ClassName("entkt.explorer", "EntExplorerEdge")
    private val EXPLORER_ROW = ClassName("entkt.explorer", "EntExplorerRow")
    private val EXPLORER_VALUE = ClassName("entkt.explorer", "EntExplorerValue")
  }

  private val classNames = GeneratedClassNames(packageName)

  fun generateFileSpec(entitySpec: EntityGenerationSpec): FileSpec {
    val schema = entitySpec.schema
    val entityName = entitySpec.entityName
    val entityClass = classNames.entity(entityName)
    val clientClass = classNames.entClient
    val objectName = classNames.explorerEntity(entityName).simpleName
    val idType = schema.id.type.toTypeName()
    val queryClass = classNames.query(entityName)
    val readRepositoryType = ENTITY_READ_REPOSITORY.parameterizedBy(viewer, entityClass, idType, queryClass)

    val columns = entitySpec.columns

    val type = objectType(objectName) {
      superclass(
        REPOSITORY_EXPLORER_ENTITY.parameterizedBy(viewer, clientClass, entityClass, idType, queryClass),
      )
      property("schema", ClassName("entkt.runtime.driver", "EntitySchema")) {
        addModifiers(KModifier.OVERRIDE)
        initializer("%T.SCHEMA", entityClass)
      }
      property("displayName", String::class.asTypeName()) {
        addModifiers(KModifier.OVERRIDE)
        initializer("%S", entityName)
      }
      // The explorer route is the schema's declared client name.
      property("routeName", String::class.asTypeName()) {
        addModifiers(KModifier.OVERRIDE)
        initializer("%S", entitySpec.clientName)
      }
      addProperty(buildColumnsProperty(columns, schema))
      addProperty(buildEdgesProperty(entitySpec))
      addProperty(buildEnumNamesProperty(schema))
      addFunction(buildReadRepositoryFunction(clientClass, readRepositoryType, entitySpec.clientName))
      addFunction(buildParseIdFunction(schema, idType))
      addFunction(buildToRowFunction(entitySpec, entityClass))
    }

    return kotlinFile(packageName, objectName) { addType(type) }
  }

  private fun buildColumnsProperty(columns: List<ColumnDescriptor>, schema: EntSchema): PropertySpec {
    val fieldsByColumn = schema.fields().associateBy { it.columnName }
    val entries = columns.map { col ->
      val filterable = !col.sensitive && supportsFilters(col.type)
      CodeBlock.of(
        "%T(name = %S, type = %T.%L, nullable = %L, unique = %L, sensitive = %L, filterable = %L, orderable = %L, entType = %S)",
        EXPLORER_COLUMN, col.name, FIELD_TYPE, col.type.name,
        col.nullable, col.uniqueIndex != null, col.sensitive, filterable, filterable,
        entTypeDisplay(col, fieldsByColumn[col.name]),
      )
    }
    return property(
      "columns",
      ClassName("kotlin.collections", "List").parameterizedBy(EXPLORER_COLUMN),
    ) {
      addModifiers(KModifier.OVERRIDE)
      initializer(entries.joinToCodeList())
    }
  }

  /** Kotlin-facing display type: scalars fixed, enums/JSON from the schema field. */
  private fun entTypeDisplay(col: ColumnDescriptor, field: entkt.schema.Field?): String = when (col.type) {
    FieldType.STRING -> "String"
    FieldType.BOOL -> "Boolean"
    FieldType.INT -> "Int"
    FieldType.LONG -> "Long"
    FieldType.FLOAT -> "Float"
    FieldType.DOUBLE -> "Double"
    FieldType.INSTANT -> "Instant"
    FieldType.DATE -> "LocalDate"
    FieldType.UUID -> "UUID"
    FieldType.BYTES -> "Bytes"
    FieldType.ENUM -> field?.enumClass?.simpleName ?: "enum"
    FieldType.JSON -> field?.jsonType?.let { simpleTypeName(it) } ?: "json"
    FieldType.PGVECTOR -> "PgVector"
  }

  /** `kotlin.collections.List<com.x.Rect>` -> `List<Rect>` for display. */
  private fun simpleTypeName(type: kotlin.reflect.KType): String = buildString {
    append((type.classifier as? kotlin.reflect.KClass<*>)?.simpleName ?: type.toString())
    if (type.arguments.isNotEmpty()) {
      append('<')
      append(type.arguments.joinToString(", ") { it.type?.let(::simpleTypeName) ?: "*" })
      append('>')
    }
    if (type.isMarkedNullable) append('?')
  }

  private fun supportsFilters(type: FieldType): Boolean = when (type) {
    FieldType.BYTES, FieldType.JSON, FieldType.PGVECTOR -> false
    else -> true
  }

  private fun buildEdgesProperty(entitySpec: EntityGenerationSpec): PropertySpec {
    val entries = entitySpec.edges.map { edge ->
      // Route to the target's declared client name, so explorer links
      // agree with the routes those entities register under.
      val targetRoute = edge.edge.target.clientName
      val join = if (edge.isManyToMany) null else edge.join
      val (cardinality, localForeignKey, targetFilter) = when (edge.edge.kind) {
        is EdgeKind.BelongsTo -> Triple("to-one", join?.sourceColumn, null)
        is EdgeKind.HasOne -> Triple("to-one", null, join?.targetColumn)
        is EdgeKind.HasMany -> Triple("to-many", null, join?.targetColumn)
        is EdgeKind.ManyToMany -> Triple("many-to-many", null, null)
      }
      CodeBlock.of(
        "%T(name = %S, targetRouteName = %S, cardinality = %S, localFkColumn = %L, targetFilterColumn = %L)",
        EXPLORER_EDGE, edge.apiName,
        targetRoute,
        cardinality,
        localForeignKey?.let { CodeBlock.of("%S", it) } ?: CodeBlock.of("null"),
        targetFilter?.let { CodeBlock.of("%S", it) } ?: CodeBlock.of("null"),
      )
    }
    return property(
      "edges",
      ClassName("kotlin.collections", "List").parameterizedBy(EXPLORER_EDGE),
    ) {
      addModifiers(KModifier.OVERRIDE)
      initializer(entries.joinToCodeList())
    }
  }

  private fun buildEnumNamesProperty(schema: EntSchema): PropertySpec {
    val enumFields = schema.fields().filter { it.type == FieldType.ENUM }
    val initializer = if (enumFields.isEmpty()) {
      CodeBlock.of("emptyMap()")
    } else {
      val entries = enumFields.map { field ->
        val constants = field.enumClass!!.java.enumConstants.joinToString(", ") { "\"${(it as Enum<*>).name}\"" }
        CodeBlock.of("%S to setOf(%L)", field.columnName, constants)
      }
      codeBlock {
        add("mapOf(\n")
        entries.forEach { add("  %L,\n", it) }
        add(")")
      }
    }
    return property(
      "enumColumnNameToConstantNames",
      ClassName("kotlin.collections", "Map").parameterizedBy(
        ClassName("kotlin", "String"),
        ClassName("kotlin.collections", "Set").parameterizedBy(ClassName("kotlin", "String")),
      ),
    ) {
      addModifiers(KModifier.OVERRIDE)
      initializer(initializer)
    }
  }

  private fun buildReadRepositoryFunction(
    clientClass: ClassName,
    readRepositoryType: TypeName,
    clientPropertyName: String,
  ): FunSpec =
    function("readRepository", readRepositoryType) {
      addModifiers(KModifier.OVERRIDE)
      parameter("client", clientClass)
      statement("return client.%L", clientPropertyName)
    }

  private fun buildParseIdFunction(schema: EntSchema, idType: TypeName): FunSpec {
    val parsedId = when (schema.id.type) {
      FieldType.INT -> CodeBlock.of("id.toIntOrNull()")
      FieldType.LONG -> CodeBlock.of("id.toLongOrNull()")
      FieldType.UUID -> CodeBlock.of(
        "try { %T.fromString(id) } catch (_: %T) { null }",
        ClassName("java.util", "UUID"), ClassName("kotlin", "IllegalArgumentException"),
      )
      else -> CodeBlock.of("id")
    }

    return function("parseId", idType.copy(nullable = true)) {
      addModifiers(KModifier.OVERRIDE)
      parameter("id", String::class.asTypeName())
      statement("return %L", parsedId)
    }
  }

  private fun buildToRowFunction(
    entitySpec: EntityGenerationSpec,
    entityClass: ClassName,
  ): FunSpec {
    val columns = entitySpec.columns
    val fieldsByColumn = entitySpec.schema.fields().associateBy { it.columnName }
    val columnNameToForeignKey = entitySpec.edgeForeignKeys.associateBy { it.columnName }

    val values = columns.map { col ->
      if (col.sensitive) {
        // Never materialize the value — and don't disclose null-ness.
        return@map CodeBlock.of("%T.redacted(%S)", EXPLORER_VALUE, col.name)
      }
      val expr: CodeBlock = if (col.name == "id") {
        CodeBlock.of("entity.id.toString()")
      } else {
        val field = fieldsByColumn[col.name]
        // FK columns first: field-backed FKs surface as an entity
        // property named after the captured Kotlin val (EdgeForeignKey
        // .propertyName), which is declaration-derived.
        val prop = columnNameToForeignKey[col.name]?.propertyName
          ?: field?.let { it.apiName }
          ?: col.name
        val access = if (col.nullable) "entity.$prop?" else "entity.$prop"
        when (col.type) {
          FieldType.STRING ->
            CodeBlock.of("%L", "entity.$prop")
          FieldType.ENUM ->
            CodeBlock.of("%L", "$access.name")
          FieldType.BYTES ->
            if (col.nullable) CodeBlock.of("%L", "entity.$prop?.let { \"bytes[\" + it.size + \"]\" }")
            else CodeBlock.of("%L", "\"bytes[\" + entity.$prop.size + \"]\"")
          else ->
            CodeBlock.of("%L", "$access.toString()")
        }
      }
      CodeBlock.of("%T.of(%S, %L)", EXPLORER_VALUE, col.name, expr)
    }

    return function("toRow", EXPLORER_ROW) {
      addModifiers(KModifier.OVERRIDE)
      parameter("entity", entityClass)
      addCode(codeBlock {
        add("return %T(\n  id = entity.id.toString(),\n  values = ", EXPLORER_ROW)
        add(values.joinToCodeList())
        add(",\n)")
      })
    }
  }
}

private fun List<CodeBlock>.joinToCodeList(): CodeBlock {
  if (isEmpty()) return CodeBlock.of("emptyList()")
  return codeBlock {
    add("listOf(\n")
    this@joinToCodeList.forEach { add("  %L,\n", it) }
    add(")")
  }
}
