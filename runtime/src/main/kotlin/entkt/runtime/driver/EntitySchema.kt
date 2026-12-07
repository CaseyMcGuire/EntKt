package entkt.runtime.driver

import entkt.schema.ColumnStorage
import entkt.schema.FieldType
import entkt.schema.OnDelete
import entkt.schema.OnUpdate

/**
 * Runtime metadata describing one entity to a [DatabaseDriver]: enough to look
 * up rows by id, evaluate predicates, and resolve edges into joins.
 *
 * The codegen emits one of these per generated entity (e.g.
 * `User.SCHEMA`) and the repository base registers it with the driver
 * during construction. Drivers MUST NOT depend on the schema DSL itself —
 * everything they need at runtime lives here.
 */
data class EntitySchema(
    /** SQL-style table name (e.g. `"users"`). */
    val table: String,
    /** Column name of the primary key (almost always `"id"`). */
    val idColumn: String,
    /**
     * Strategy used to generate ids on insert when the caller doesn't
     * supply one. The driver consults this when building a row.
     */
    val idStrategy: IdStrategy,
    /**
     * Every column the entity carries, in declaration order: id first,
     * then declared/mixin fields, then any synthesized edge FKs. Carries
     * enough type information for SQL drivers to emit DDL without
     * reflecting on the generated entity classes.
     */
    val columns: List<ColumnMetadata>,
    /**
     * Outgoing edges keyed by their delegated Kotlin property names.
     * For `val outgoing by hasMany<Friendship>()`, the key is `"outgoing"`.
     * FK column names are independent and live in each edge's join metadata.
     *
     * DatabaseDriver authors: predicates reaching a driver carry the relationship
     * identifier too, so a lookup with the value out of a `Predicate` matches.
     * Each entry is the join recipe — see [EdgeMetadata].
     */
    val edges: Map<String, EdgeMetadata>,
    /**
     * Composite indexes declared on the entity. Single-column unique
     * constraints live on [ColumnMetadata.unique] instead.
     */
    val indexes: List<IndexMetadata> = emptyList(),
    /** Required inverse to-one relationships, enforced at transaction commit. */
    val requiredOneConstraints: List<RequiredOneConstraint> = emptyList(),
    /** Plain-text schema documentation, if any. Does not affect storage or migrations. */
    val comment: String? = null,
)

/**
 * One column on a registered entity. Drivers that need to materialize
 * a table (Postgres, SQLite, etc.) read [type] and [nullable] to pick
 * the right SQL type and constraints.
 */
data class ColumnMetadata(
    /** snake_case column name as it appears in `DatabaseDriver` row maps. */
    val name: String,
    /** Logical type, mapped to a SQL type by each driver. */
    val type: FieldType,
    /** Whether the column accepts NULL values. */
    val nullable: Boolean,
    /** True iff this column is the entity's primary key. */
    val primaryKey: Boolean = false,
    /** True if this column carries a single-column UNIQUE constraint. */
    val unique: Boolean = false,
    /** Foreign key reference, if this column points at another table's id. */
    val references: ForeignKeyRef? = null,
    /** Documentation comment from the schema DSL, if any. */
    val comment: String? = null,
    /**
     * True when the schema field was marked `.sensitive()`. A framework-wide
     * display contract: surfaces that render values (generated `toString()`,
     * the ent explorer) must redact this column by default. Storage behavior is
     * unaffected.
     */
    val sensitive: Boolean = false,
    /**
     * Default value declared on the schema DSL (`.default(...)` /
     * `.defaultNow()`), or null when none. Holds the raw Kotlin value —
     * a primitive, an enum constant, or the sentinel `"now"` for a
     * `INSTANT` `defaultNow()` — which each
     * [entkt.migrations.TypeMapper] converts into a SQL `DEFAULT`
     * expression for its dialect.
     *
     * Consumed only on the migration path: [DatabaseDriver]s never apply column
     * defaults at runtime (the generated `create()` bakes them in from
     * `Field.default` directly), so the generated `SCHEMA` literal leaves
     * this null. The migration builder
     * (`entkt.codegen.buildEntitySchemas`) populates it so
     * `NormalizedSchema.fromEntitySchemas` can emit `DEFAULT` clauses.
     */
    val default: Any? = null,
    /**
     * Native storage metadata (Postgres `pgvector`, etc.) when this column is
     * more than a plain [type] → SQL-type mapping. Null for ordinary columns.
     * Drivers dispatch bind/decode on `ColumnStorage.Native.codec`; migrations
     * render its `sqlType` and required extension.
     */
    val storage: ColumnStorage? = null,
    /**
     * Serialization metadata for a `FieldType.JSON` column. Null for non-JSON
     * columns; required for JSON columns at
     * registration. The driver encodes/decodes the field through its
     * configured [JsonColumnCodec], which reads this metadata.
     */
    val json: JsonColumnMetadata? = null,
)

/**
 * Serialization metadata attached to a typed JSON column: the full Kotlin
 * type (mapper-neutral) plus which JSON [mapper] the generated code targets,
 * and — for the kotlinx mapper — the statically-emitted serializer. The
 * configured `Json`/`ObjectMapper` instance belongs to the driver's
 * [JsonColumnCodec], not here.
 */
data class JsonColumnMetadata(
    /**
     * Raw classifier class of the field's type — `List::class` for a
     * `json<List<Rect>>` column. Backs the driver's (erased) write-time
     * `isInstance` check.
     */
    val klass: kotlin.reflect.KClass<*>,
    /**
     * Mapper-neutral full Kotlin type, type arguments included — codegen
     * emits `typeOf<List<Rect>>()`. Reflective codecs (Jackson) build their
     * own type representation from this.
     */
    val kType: kotlin.reflect.KType,
    /**
     * Rendered Kotlin type including type arguments
     * (`kotlin.collections.List<com.example.Rect>`), for diagnostics — [klass]
     * alone can't name the element type.
     */
    val typeName: String,
    /**
     * Stable id of the JSON mapper this column's generated code targets —
     * [JsonMapperIds.KOTLINX] unless codegen ran with a different
     * `jsonMapper`. Checked against the driver codec's [JsonColumnCodec.id]
     * at `register()` so a generate/configure mismatch fails at startup,
     * never silently.
     */
    val mapper: String,
    /**
     * The statically-emitted kotlinx serializer. Present exactly when
     * [mapper] is [JsonMapperIds.KOTLINX]; other codecs resolve their own
     * (de)serialization from [kType].
     */
    val kotlinxSerializer: kotlinx.serialization.KSerializer<*>? = null,
) {
    init {
        require((mapper == JsonMapperIds.KOTLINX) == (kotlinxSerializer != null)) {
            if (kotlinxSerializer == null) {
                "JsonColumnMetadata for $typeName: mapper '${JsonMapperIds.KOTLINX}' requires kotlinxSerializer"
            } else {
                "JsonColumnMetadata for $typeName: kotlinxSerializer must be null for mapper '$mapper'"
            }
        }
    }
}

/**
 * Describes a foreign key reference from one column to another table's
 * column. SQL drivers use this to emit `REFERENCES`, `ON DELETE` and
 * `ON UPDATE` clauses.
 */
data class ForeignKeyRef(
    /** Target table name. */
    val table: String,
    /** Target column name (usually `"id"`). */
    val column: String,
    /**
     * Referential action when the referenced row is deleted.
     * `null` means the driver infers from column nullability
     * (SET NULL for nullable, NO ACTION for required).
     */
    val onDelete: OnDelete? = null,
    /**
     * Referential action when the referenced row's key changes.
     * `null` means none is declared, which is NO ACTION.
     */
    val onUpdate: OnUpdate? = null,
    /**
     * Name of the foreign key constraint.
     * `null` means none is declared, and [resolveConstraintName] derives one.
     */
    val constraintName: String? = null,
) {
    companion object {
        /** The name a foreign key on [table].[column] gets when the schema declares none. */
        fun defaultConstraintName(table: String, column: String): String = "fk_${table}_$column"
    }

    /** The constraint's name on [table].[column]: the declared [constraintName], or the default. */
    fun resolveConstraintName(table: String, column: String): String =
        constraintName ?: defaultConstraintName(table, column)
}

/**
 * A composite index on one or more columns. Single-column unique
 * constraints are expressed directly on [ColumnMetadata.unique]; this
 * type covers multi-column and non-unique indexes declared via the
 * schema DSL's `index(...)` method.
 */
data class IndexMetadata(
    /** Column names in index order. */
    val columns: List<String>,
    /** Whether this is a UNIQUE index. */
    val unique: Boolean = false,
    /** The index name. */
    val name: String,
    /** Optional SQL WHERE clause for partial indexes (e.g. `"active = true"`). */
    val where: String? = null,
    /**
     * Index access method, e.g. `"hnsw"` / `"ivfflat"` for `pgvector`. Null =
     * the dialect default (btree).
     */
    val using: String? = null,
    /**
     * Per-column operator class, e.g. `["vector_cosine_ops"]`. Null for btree.
     */
    val opclasses: List<String>? = null,
    /**
     * Index storage parameters rendered as `WITH (k = v, ...)`, e.g. IVFFlat
     * `{"lists": "100"}` or HNSW `{"m": "16"}`. Null/empty = no `WITH` clause.
     */
    val with: Map<String, String>? = null,
)

/**
 * How a single edge resolves into a join between two tables.
 *
 * Both directions of an edge use the same shape — given a row from
 * the *source* table, find target rows where
 * `target[targetColumn] == source[sourceColumn]`.
 *
 * Examples for `User`/`Post` (Post owns the FK as `author_id`):
 * - `User.posts`: `targetTable=posts, sourceColumn=id, targetColumn=author_id`
 * - `Post.author`: `targetTable=users, sourceColumn=author_id, targetColumn=id`
 *
 * Many-to-many edges set the junction fields. For `Group → users`
 * through `user_groups`:
 * - `targetTable=users, sourceColumn=id, targetColumn=id`
 * - `junctionTable=user_groups, junctionSourceColumn=group_id,
 *    junctionTargetColumn=user_id`
 */
data class EdgeMetadata(
    val targetTable: String,
    val sourceColumn: String,
    val targetColumn: String,
    /** Junction table for M2M edges; null for direct edges. */
    val junctionTable: String? = null,
    /** Column on the junction table that references the source. */
    val junctionSourceColumn: String? = null,
    /** Column on the junction table that references the target. */
    val junctionTargetColumn: String? = null,
    /** Documentation comment from the schema DSL, if any. */
    val comment: String? = null,
)

/**
 * How a [DatabaseDriver] should populate the id column when [DatabaseDriver.insert] is
 * called without one. UUIDs are minted by the generated `save()` (so
 * the caller can see the id without a round trip), but numeric auto-ids
 * are assigned by the driver itself — only the driver knows which ids
 * are already taken.
 */
enum class IdStrategy {
    /** DatabaseDriver assigns the next available `Int` per table. */
    AUTO_INT,
    /** DatabaseDriver assigns the next available `Long` per table. */
    AUTO_LONG,
    /** Caller (generated `save()`) provides a `UUID`. */
    CLIENT_UUID,
    /** Caller provides any id of any type — the driver just stores it. */
    EXPLICIT,
}
