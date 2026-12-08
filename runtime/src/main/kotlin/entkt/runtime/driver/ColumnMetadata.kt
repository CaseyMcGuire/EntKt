package entkt.runtime.driver

import entkt.schema.ColumnStorage
import entkt.schema.FieldType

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
