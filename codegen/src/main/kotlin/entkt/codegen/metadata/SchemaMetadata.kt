package entkt.codegen.metadata

import com.squareup.kotlinpoet.ClassName
import com.squareup.kotlinpoet.ParameterizedTypeName
import com.squareup.kotlinpoet.ParameterizedTypeName.Companion.parameterizedBy
import entkt.runtime.driver.RequiredOneConstraint
import entkt.schema.Edge
import entkt.schema.EdgeKind
import entkt.schema.EntSchema
import entkt.schema.FieldType

internal val ENTITY_SCHEMA = ClassName("entkt.runtime.driver", "EntitySchema")
internal val VIEWER_CONTEXT = ClassName("entkt.runtime.privacy", "ViewerContext")
internal val FIELD_TYPE = ClassName("entkt.schema", "FieldType")

/** The `ViewerContext` type generated code declares for the application's [viewer] type. */
internal fun viewerContextType(viewer: ClassName): ParameterizedTypeName =
    VIEWER_CONTEXT.parameterizedBy(viewer)

/**
 * The [IdStrategy] enum variant that matches this schema's id declaration.
 * UUIDs are minted by the generated `save()`; numeric ids with
 * `autoIncrement` are assigned by the driver; everything else forces the
 * caller to supply an id.
 */
internal fun idStrategyName(schema: EntSchema): String {
    val id = schema.id
    return when {
        id.type == FieldType.UUID -> "CLIENT_UUID"
        id.type == FieldType.INT && id.autoIncrement -> "AUTO_INT"
        id.type == FieldType.LONG && id.autoIncrement -> "AUTO_LONG"
        else -> "EXPLICIT"
    }
}

/**
 * Resolve [edge]'s join columns based on its [EdgeKind].
 *
 * - **BelongsTo**: the FK sits on this row, in the exact declared column.
 * - **HasMany / HasOne**: the FK sits on the target row, in the column of the
 *   `belongsTo` that names this edge as its inverse.
 * - **ManyToMany**: handled by [resolveM2MEdgeJoin]; returns null here.
 *
 * Also returns null for a `hasMany` or `hasOne` that no single `belongsTo` names, which
 * validation reports.
 */
internal fun resolveEdgeJoin(
    edge: Edge,
    source: EntSchema,
): EdgeJoin.Direct? {
    when (val kind = edge.kind) {
        is EdgeKind.ManyToMany -> return null

        is EdgeKind.BelongsTo -> return EdgeJoin.Direct(sourceColumn = kind.column, targetColumn = "id")

        is EdgeKind.HasMany, is EdgeKind.HasOne -> {
            val inverse = source.findInverseEdge(edge) ?: return null
            val inverseBelongsTo = inverse.kind as EdgeKind.BelongsTo

            return EdgeJoin.Direct(sourceColumn = "id", targetColumn = inverseBelongsTo.column)
        }
    }
}

/** Shared by generated runtime metadata and the migration schema builder. */
internal fun requiredOneConstraintsFor(schema: EntSchema): List<RequiredOneConstraint> =
    schema.edges().mapNotNull { edge ->
        val kind = edge.kind
        if (kind !is EdgeKind.HasOne || !kind.required) return@mapNotNull null
        val join = resolveEdgeJoin(edge, schema) ?: return@mapNotNull null
        RequiredOneConstraint(edge.name, edge.target.tableName, join.targetColumn)
    }

/**
 * Resolve a many-to-many edge's join through its junction table. The junction declares a
 * `belongsTo` edge to each side, and `through.sourceEdge` / `through.targetEdge` name them.
 */
internal fun resolveM2MEdgeJoin(edge: Edge): EdgeJoin.Junction? {
    val m2m = edge.kind as? EdgeKind.ManyToMany ?: return null
    val through = m2m.through
    val junctionEdges = through.junction.edges()

    val sourceEdge = junctionEdges.first { junctionEdge -> junctionEdge.name == through.sourceEdge }
    val targetEdge = junctionEdges.first { junctionEdge -> junctionEdge.name == through.targetEdge }
    val sourceBelongsTo = sourceEdge.kind as EdgeKind.BelongsTo
    val targetBelongsTo = targetEdge.kind as EdgeKind.BelongsTo

    return EdgeJoin.Junction(
        sourceColumn = "id",
        targetColumn = "id",
        junctionTable = through.junction.tableName,
        junctionSourceColumn = sourceBelongsTo.column,
        junctionTargetColumn = targetBelongsTo.column,
    )
}
