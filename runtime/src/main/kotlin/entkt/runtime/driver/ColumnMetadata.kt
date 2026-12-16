package entkt.runtime.driver

import entkt.schema.ColumnStorage
import entkt.schema.FieldType

/**
 * One column on a registered entity. Drivers that need to materialize
 * a table (Postgres, SQLite, etc.) read [fieldType] and [isNullable] to pick
 * the right SQL type and constraints.
 */
data class ColumnMetadata(
    /** snake_case column name as it appears in `DatabaseDriver` row maps. */
    val name: String,
    /** Logical type, mapped to a SQL type by each driver. */
    val fieldType: FieldType,
    val isNullable: Boolean,
    val isPrimaryKey: Boolean = false,
    /**
     * True when the schema declares a unique index on this column alone, with
     * `.uniqueIndex()`. The primary key's own index does not count.
     */
    val hasUniqueIndex: Boolean = false,
    val foreignKey: ForeignKeyRef? = null,
    /** Documentation comment from the schema DSL, if any. */
    val comment: String? = null,
    /**
     * True when the schema field was marked `.sensitive()`. A framework-wide
     * display contract: surfaces that render values (generated `toString()`,
     * the ent explorer) must redact this column by default. Storage behavior is
     * unaffected.
     */
    val isSensitive: Boolean = false,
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
     * (`entkt.codegen.EntitySchemaBuilder.buildEntitySchemas`) populates it so
     * `NormalizedSchema.fromEntitySchemas` can emit `DEFAULT` clauses.
     */
    val defaultValue: Any? = null,
    /**
     * Native storage metadata (Postgres `pgvector`, etc.) when this column is
     * more than a plain [fieldType] → SQL-type mapping. Null for ordinary columns.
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
    val jsonMetadata: JsonColumnMetadata? = null,
) {
    companion object {
        /** Display text for a value whose column is marked [ColumnMetadata.isSensitive]. */
        const val REDACTED_VALUE = "<redacted by EntKt>"
    }
}
