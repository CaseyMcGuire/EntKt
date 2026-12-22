package entkt.codegen.metadata

import entkt.codegen.columnName
import entkt.schema.EdgeKind
import entkt.schema.EntSchema
import entkt.schema.FieldType
import entkt.schema.OnDelete
import entkt.schema.OnUpdate

/**
 * One column descriptor as it should appear in the generated
 * `EntitySchema.columns` list. Captured as a plain Kotlin record so
 * codegen can fold it into either the runtime [entkt.runtime.driver.ColumnMetadata]
 * literal or other emitters without re-deriving nullability.
 */
internal data class ColumnDescriptor(
    val name: String,
    val type: FieldType,
    val nullable: Boolean,
    val primaryKey: Boolean = false,
    val unique: Boolean = false,
    /** If non-null, this column is an FK referencing (table, column). */
    val references: Pair<String, String>? = null,
    /** Referential action on delete for FK columns. */
    val onDelete: OnDelete? = null,
    /** Referential action on update for FK columns. */
    val onUpdate: OnUpdate? = null,
    /** Declared foreign key constraint name for FK columns, if any. */
    val constraintName: String? = null,
    /** Documentation comment from the schema DSL, if any. */
    val comment: String? = null,
    /** True when the schema field was marked `.sensitive()`. */
    val sensitive: Boolean = false,
    /**
     * Raw default value from the field's `.default(...)` / `.defaultNow()`
     * modifier, or null. Carried through to
     * [entkt.runtime.driver.ColumnMetadata.defaultValue] on the migration path so the
     * differ can emit `DEFAULT` clauses.
     */
    val default: Any? = null,
    /** Native storage metadata (pgvector, etc.) from `Field.storage`, or null. */
    val storage: entkt.schema.ColumnStorage? = null,
    /** Full `@Serializable` Kotlin type for a JSON column (`Field.jsonType`), or null. */
    val jsonType: kotlin.reflect.KType? = null,
) {
    companion object {
        /**
         * Every column backing the entity, in declaration order: `id` first,
         * then declared fields, then any synthesized edge FKs. Used to build
         * the `columns` list on the generated [entkt.runtime.driver.EntitySchema]
         * constant so SQL drivers can enumerate them — type and all — without
         * reflection.
         */
        fun allOf(schema: EntSchema): List<ColumnDescriptor> {
            val fields = schema.fields()
            // Column metadata is storage-oriented: backing FK columns come from
            // the declared field (which carries the comment and default)
            // with edge metadata layered on via `explicitFieldEdges`. Drop
            // field-backed entries from the FK list here so the same column
            // isn't emitted twice.
            val edgeForeignKeys = EdgeForeignKey.allOf(schema).filterNot { it.isFieldBacked }

            // Edges with .field(handle) re-use a declared field as their FK
            // column. Build a lookup so the declared field picks up the FK
            // reference, onDelete and onUpdate actions, and unique constraint
            // from the edge.
            val explicitFieldEdges = mutableMapOf<String, ExplicitFieldEdge>()
            for (edge in schema.edges()) {
                if (edge.kind !is EdgeKind.BelongsTo) continue
                val belongsTo = edge.kind as EdgeKind.BelongsTo
                val f = belongsTo.field ?: continue
                explicitFieldEdges[f] = ExplicitFieldEdge(
                    targetTable = edge.target.tableName,
                    onDelete = belongsTo.onDelete,
                    onUpdate = belongsTo.onUpdate,
                    constraintName = belongsTo.constraintName,
                    unique = belongsTo.unique,
                )
            }

            return buildList {
                add(
                    ColumnDescriptor(
                        name = "id",
                        type = schema.id.type,
                        nullable = false,
                        primaryKey = true,
                    ),
                )
                for (field in fields) {
                    val col = field.columnName
                    val edgeRef = explicitFieldEdges[field.name]
                    val fieldNullable = field.nullable
                    add(
                        ColumnDescriptor(
                            name = col,
                            type = field.type,
                            nullable = fieldNullable,
                            unique = field.unique || (edgeRef?.unique == true),
                            references = edgeRef?.let { it.targetTable to "id" },
                            onDelete = edgeRef?.onDelete,
                            onUpdate = edgeRef?.onUpdate,
                            constraintName = edgeRef?.constraintName,
                            comment = field.comment,
                            sensitive = field.sensitive,
                            default = field.default,
                            storage = field.storage,
                            jsonType = field.jsonType,
                        ),
                    )
                }
                for (foreignKey in edgeForeignKeys) {
                    add(
                        ColumnDescriptor(
                            name = foreignKey.columnName,
                            type = foreignKey.idType,
                            nullable = !foreignKey.required,
                            unique = foreignKey.unique,
                            references = foreignKey.targetTable to "id",
                            onDelete = foreignKey.onDelete,
                            onUpdate = foreignKey.onUpdate,
                            constraintName = foreignKey.constraintName,
                            default = foreignKey.default,
                        ),
                    )
                }
            }
        }
    }
}

/**
 * Info carried from a `belongsTo(...).field(handle)` edge to the backing
 * field's [ColumnDescriptor]. Captures the FK reference, its declared
 * constraint name, ON DELETE and ON UPDATE actions, and whether the edge
 * declared `.uniqueIndex()`.
 */
private data class ExplicitFieldEdge(
    val targetTable: String,
    val onDelete: OnDelete?,
    val onUpdate: OnUpdate?,
    val constraintName: String?,
    val unique: Boolean,
)
