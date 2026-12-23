package entkt.codegen

import entkt.codegen.metadata.IndexColumnGenerationSpec
import entkt.schema.Edge
import entkt.schema.EntSchema
import entkt.schema.Field

// ------------------------------------------------------------------
// The single authority for generated Kotlin names.
//
// entkt performs no inflection and no storage-to-Kotlin normalization.
// A generated public identifier comes from exactly one of:
//
//   - the concrete schema class simple name (entity and entity-prefixed
//     types) — [entityName] below;
//   - the schema's declared `clientName` (client/config properties);
//   - a field or edge's Kotlin declaration name, bound through `by`
//     (everything else) — [apiName] below;
//   - a fixed framework name (`id`, and the mechanical affixes applied
//     to a [generatedStem]).
//
// Storage strings — table, column, edge, and index names — stay storage
// metadata: they drive DDL, joins, edge lookup, migration identity, and
// driver row keys, and never name a Kotlin member.
//
// See `docs/02-schema.md#names`.
// ------------------------------------------------------------------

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
 * The generated API name for this field: the Kotlin `val` it was
 * declared as, never its column.
 *
 * Non-null once the schema is validated: validation rejects any
 * registered builder that never bound a declaration name, so a null
 * here means codegen is reading a schema that was not validated.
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
 * A declaration name with only its first character title-cased, for
 * composing the generated API family around it: `posts` → `queryPosts`,
 * `loadPosts`, `eagerPosts`; `primaryAuthor` → `primaryAuthorId`.
 *
 * These affixes are mechanical, not linguistic. Nothing here parses,
 * translates, singularizes, or pluralizes the declaration.
 */
internal fun String.generatedStem(): String = replaceFirstChar { it.uppercase() }

/**
 * The name of the private nullable field in which a draft holds a required value until the
 * property's non-null getter is read, for the generated property with this name. The leading
 * underscore and `Staging` suffix keep it apart from any user-declared property.
 */
internal fun String.stagingFieldName(): String = "_${this}Staging"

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
