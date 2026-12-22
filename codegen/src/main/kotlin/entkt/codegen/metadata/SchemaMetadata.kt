package entkt.codegen.metadata

import com.squareup.kotlinpoet.ClassName
import com.squareup.kotlinpoet.ParameterizedTypeName
import com.squareup.kotlinpoet.ParameterizedTypeName.Companion.parameterizedBy
import entkt.runtime.driver.RequiredOneConstraint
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

/** Shared by generated runtime metadata and the migration schema builder. */
internal fun requiredOneConstraintsFor(schema: EntSchema): List<RequiredOneConstraint> =
    schema.edges().mapNotNull { edge ->
        val kind = edge.kind
        if (kind !is EdgeKind.HasOne || !kind.required) return@mapNotNull null
        val join = EdgeJoin.Direct.from(edge, schema) ?: return@mapNotNull null
        RequiredOneConstraint(edge.name, edge.target.tableName, join.targetColumn)
    }
