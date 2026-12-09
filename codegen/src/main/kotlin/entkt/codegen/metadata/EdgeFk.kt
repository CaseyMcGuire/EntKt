package entkt.codegen.metadata

import entkt.codegen.apiName
import entkt.schema.EdgeKind
import entkt.schema.EntSchema
import entkt.schema.Field
import entkt.schema.FieldType
import entkt.schema.OnDelete
import entkt.schema.OnUpdate

/**
 * A foreign-key surface derived from a `belongsTo` edge. The FK column
 * is the exact storage name supplied to `belongsTo`. Without a backing
 * field, the Kotlin property is `${edgeDeclaration}Id`. With `.field(handle)`,
 * it is the backing field's Kotlin declaration name; the two declarations
 * must agree on the storage column.
 */
data class EdgeFk(
    /** Relationship declaration name — the driver's edge-lookup key. */
    val edgeName: String,
    /**
     * The edge's Kotlin declaration name, for caller-facing text. The
     * FK's own API name is [propertyName]; this is the relationship the
     * caller wrote, e.g. `curator` for the FK `curatorId`.
     */
    val edgeApiName: String,
    val propertyName: String,
    val columnName: String,
    val targetName: String,
    val targetTable: String,
    val idType: FieldType,
    val required: Boolean,
    val unique: Boolean = false,
    val onDelete: OnDelete? = null,
    val onUpdate: OnUpdate? = null,
    /** Declared name of the foreign key constraint, if any. */
    val constraintName: String? = null,
    /**
     * `true` when the FK column was declared as an explicit scalar
     * field via `belongsTo(...).field(handle)`. The same column must
     * not also be emitted through the scalar field code path — use
     * [scalarFields] to get the filtered view.
     */
    val isFieldBacked: Boolean = false,
    /**
     * Create-time default for the FK value, carried from the backing
     * field's `.default(...)` modifier. Implicit FKs have no DSL surface
     * for defaults so this is always `null` for them. Applied to the
     * create save path with explicit-null-wins semantics for nullable
     * FKs (see [assignedFieldName]).
     */
    val default: Any? = null,
    /**
     * `true` when the relationship is immutable — set on create only,
     * never on update. Either the edge's `.immutable()` or an immutable
     * backing field enables this restriction.
     */
    val immutable: Boolean = false,
    /**
     * `true` when the backing field is `.sensitive()`. The generated
     * entity `toString()` redacts the FK value as `***` for sensitive
     * field-backed FKs, matching the existing scalar-field behavior.
     * Implicit FKs have no DSL surface for `.sensitive()` so this is
     * always `false` for them.
     */
    val sensitive: Boolean = false,
    /**
     * KDoc applied to every generated FK property (entity, create/update
     * builders, hook states). For field-backed edges this is the
     * backing field's `.comment(...)` if set, falling back to the edge's
     * own `.comment(...)`. For implicit edges this is the edge's
     * `.comment(...)`.
     */
    val comment: String? = null,
)

/**
 * Private nullable staging field name used by builders to hold required
 * field or FK values before the public non-null getter is read. The leading
 * underscore + `Staging` suffix keeps the name out of the public API and
 * distinct from any user-declared property.
 */
internal fun stagingFieldName(propertyName: String): String = "_${propertyName}Staging"

/**
 * Private "has the caller explicitly assigned this FK property?" flag
 * used by the nullable-FK-with-default path. Lets the create save body
 * distinguish "untouched (apply default)" from "explicitly set to null
 * (suppress default)"; explicit null wins over defaults.
 */
internal fun assignedFieldName(propertyName: String): String = "_${propertyName}Assigned"

/**
 * Compute the FK surfaces for a schema's `belongsTo` edges — implicit
 * and field-backed alike. Other edge kinds keep their FK on the
 * opposite side or in a junction table.
 */
fun computeEdgeFks(
    schema: EntSchema,
    schemaToEntityName: Map<EntSchema, String>,
): List<EdgeFk> {
    // Look up backing fields by name so field-backed FKs can carry the
    // backing field's `.default(...)` value into the EdgeFk metadata.
    // Implicit edges have no DSL surface for defaults.
    val fieldsByName: Map<String, Field> by lazy { schema.fields().associateBy { it.name } }
    return schema.edges()
        .filter { it.kind is EdgeKind.BelongsTo }
        .mapNotNull { edge ->
            val belongsTo = edge.kind as EdgeKind.BelongsTo
            val targetName = schemaToEntityName[edge.target] ?: return@mapNotNull null
            val backingColumn = belongsTo.field
            if (backingColumn != null) {
                val backingField = fieldsByName[backingColumn]
                // A field-backed FK takes its generated API name from the
                // backing field's Kotlin declaration, never from the
                // column. There is no fallback: finalization guarantees
                // every registered field carries a declaration name, so a
                // missing backing field here means the edge references a
                // column no field declares.
                val fkPropertyName = backingField?.apiName
                    ?: error(
                        "Edge '${edge.apiName}' (storage '${edge.name}'): .field(...) references column '$backingColumn', " +
                            "which no field on this schema declares.",
                    )
                EdgeFk(
                    edgeName = edge.name,
                    edgeApiName = edge.apiName,
                    propertyName = fkPropertyName,
                    columnName = backingColumn,
                    targetName = targetName,
                    targetTable = edge.target.tableName,
                    idType = edge.target.id.type,
                    required = belongsTo.required,
                    unique = belongsTo.unique,
                    onDelete = belongsTo.onDelete,
                    onUpdate = belongsTo.onUpdate,
                    constraintName = belongsTo.constraintName,
                    isFieldBacked = true,
                    default = backingField?.default,
                    immutable = belongsTo.immutable || backingField?.immutable == true,
                    sensitive = backingField?.sensitive == true,
                    comment = backingField?.comment ?: edge.comment,
                )
            } else {
                EdgeFk(
                    edgeName = edge.name,
                    edgeApiName = edge.apiName,
                    propertyName = "${edge.apiName}Id",
                    columnName = belongsTo.column,
                    targetName = targetName,
                    targetTable = edge.target.tableName,
                    idType = edge.target.id.type,
                    required = belongsTo.required,
                    unique = belongsTo.unique,
                    onDelete = belongsTo.onDelete,
                    onUpdate = belongsTo.onUpdate,
                    constraintName = belongsTo.constraintName,
                    immutable = belongsTo.immutable,
                    comment = edge.comment,
                )
            }
        }
}

/**
 * Scalar fields excluding any column that backs a
 * `belongsTo(...).field(handle)` edge. The backing column is emitted
 * via [computeEdgeFks] instead so it picks up relationship-FK
 * semantics (non-null type on required FKs, throw-on-unassigned getter,
 * setter null-reject, dirty tracking, patch lowering).
 */
fun scalarFields(schema: EntSchema): List<Field> {
    val backingColumns = schema.edges()
        .mapNotNull { (it.kind as? EdgeKind.BelongsTo)?.field }
        .toSet()
    if (backingColumns.isEmpty()) return schema.fields()
    return schema.fields().filterNot { it.name in backingColumns }
}
