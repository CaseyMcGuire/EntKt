package entkt.codegen

import entkt.codegen.metadata.IndexColumnGenerationSpec
import entkt.schema.Edge
import entkt.schema.EntSchema
import entkt.schema.Field

// Where generated Kotlin names come from. entkt does not inflect names or derive them from
// storage names. A generated name is the schema class's simple name ([entityName]), the schema's
// `clientName`, the Kotlin declaration of a field or edge ([apiName]), or a fixed framework name.
// Table, column and index names never name a Kotlin member. See `docs/02-schema.md#names`.

internal const val ANONYMOUS_SCHEMA_ERROR =
  "Anonymous schema classes cannot be generated: an entity name comes from the " +
    "concrete schema class, and an anonymous object has none. Declare the schema " +
    "as a named class."

/**
 * The name of the generated entity class, and the prefix of its other
 * generated types (`UserQuery`, `UserRepo`).
 */
internal val EntSchema.entityName: String
  get() = this::class.simpleName ?: error(ANONYMOUS_SCHEMA_ERROR)

/** The database column name for this field. */
internal val Field.columnName: String get() = name

/**
 * The field's name in the generated API: the Kotlin `val` it was declared as, never its column.
 * It is non-null for a validated schema.
 */
internal val Field.apiName: String
  get() = declarationName ?: error(
    "Field '$name' has no declaration name. Schemas must be validated before codegen " +
      "reads them, and validation rejects unbound declarations.",
  )

/**
 * The generated API name for this edge: the Kotlin `val` it was
 * declared as, never its storage name or its target type.
 */
internal val Edge.apiName: String
  get() = declarationName ?: error(
    "Edge '$name' has no declaration name. Schemas must be validated before codegen " +
      "reads them, and validation rejects unbound declarations.",
  )

/**
 * The name with its first character in upper case, for building names around it: `posts` gives
 * `queryPosts` and `loadPosts`. Nothing is made singular or plural.
 */
internal fun String.generatedStem(): String = replaceFirstChar { it.uppercase() }

/**
 * The name of the private nullable field in which a draft holds a required value until the
 * property's non-null getter is read, for the generated property with this name. The leading
 * underscore keeps it apart from any user-declared property.
 */
internal fun String.stagingFieldName(): String = "_$this"

/**
 * The simple name of the generated index stage class reached by these columns: each property name
 * as a [generatedStem], joined. `(authorId, createdAt)` gives `AuthorIdCreatedAt`.
 */
internal fun List<IndexColumnGenerationSpec>.stageClassSimpleName(): String =
  joinToString("") { column -> column.propertyName.generatedStem() }

/** The simple name of the generated range stage class for [rangeColumn] after these columns. */
internal fun List<IndexColumnGenerationSpec>.rangeStageClassSimpleName(
  rangeColumn: IndexColumnGenerationSpec,
): String =
  (this + rangeColumn).stageClassSimpleName() + "Range"
