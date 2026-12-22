package entkt.codegen

import entkt.codegen.metadata.ColumnDescriptor
import entkt.codegen.metadata.EdgeJoin
import entkt.codegen.metadata.idStrategyName
import entkt.codegen.validation.SchemaValidator
import entkt.runtime.driver.ColumnMetadata
import entkt.runtime.driver.EdgeMetadata
import entkt.runtime.driver.EntitySchema
import entkt.runtime.driver.ForeignKeyRef
import entkt.runtime.driver.IdStrategy
import entkt.runtime.driver.IndexMetadata
import entkt.runtime.driver.RequiredOneConstraint
import entkt.schema.Edge
import entkt.schema.EdgeKind
import entkt.schema.EntSchema

/**
 * Builds [EntitySchema] objects directly from [EntSchema] definitions,
 * using the same logic as the codegen emitter but producing runtime
 * objects instead of KotlinPoet code.
 *
 * This is used by the Flyway migration workflow so it can compute
 * schema diffs without needing the compiled generated code.
 */
object EntitySchemaBuilder {
    /** Validates [schemas], then builds the [EntitySchema] of each one. */
    fun buildEntitySchemas(schemas: List<EntSchema>): List<EntitySchema> {
        SchemaValidator.validateOrThrow(schemas)
        return schemas.map { schema ->
            buildEntitySchema(schema)
        }
    }

    internal fun buildEntitySchema(schema: EntSchema): EntitySchema {
        val table = schema.tableName
        val columns = ColumnDescriptor.allOf(schema)
        val schemaIndexes = schema.indexes()

        return EntitySchema(
            tableName = table,
            idColumnName = "id",
            idStrategy = IdStrategy.valueOf(idStrategyName(schema)),
            columns = columns.map { col ->
                ColumnMetadata(
                    name = col.name,
                    fieldType = col.type,
                    isNullable = col.nullable,
                    isPrimaryKey = col.primaryKey,
                    hasUniqueIndex = col.unique,
                    foreignKey = col.references?.let { (t, c) -> ForeignKeyRef(t, c, col.onDelete, col.onUpdate, col.constraintName) },
                    comment = col.comment,
                    isSensitive = col.sensitive,
                    defaultValue = col.default,
                    storage = col.storage,
                )
            },
            edgeNameToEdgeMetadata = buildEdgeMap(schema),
            requiredOneConstraints = buildRequiredOneConstraints(schema),
            indexes = schemaIndexes.map { idx ->
                IndexMetadata(
                    columnNames = idx.fields,
                    isUnique = idx.unique,
                    name = idx.name,
                    whereClause = idx.where,
                    accessMethod = idx.using,
                    operatorClasses = idx.opclasses,
                    storageParameterNameToValue = idx.with,
                )
            },
            comment = schema.comment,
        )
    }

    /**
     * Builds one constraint for each required `hasOne` edge of [schema]. The generated `SCHEMA`
     * constant carries the same list.
     */
    internal fun buildRequiredOneConstraints(schema: EntSchema): List<RequiredOneConstraint> =
        schema.edges().mapNotNull { edge ->
            val kind = edge.kind
            if (kind !is EdgeKind.HasOne || !kind.required) return@mapNotNull null
            val join = EdgeJoin.Direct.from(edge, schema) ?: return@mapNotNull null
            RequiredOneConstraint(edge.name, edge.target.tableName, join.targetColumn)
        }

    /**
     * Maps each edge name to how that edge joins its target. A `hasMany` or `hasOne`
     * that no single `belongsTo` names has no join and is left out; validation reports it.
     */
    private fun buildEdgeMap(schema: EntSchema): Map<String, EdgeMetadata> {
        val map = mutableMapOf<String, EdgeMetadata>()
        for (edge in schema.edges()) {
            val join = if (edge.kind is EdgeKind.ManyToMany) {
                EdgeJoin.Junction.from(edge)
            } else {
                EdgeJoin.Direct.from(edge, schema)
            } ?: continue
            map[edge.name] = buildEdgeMetadata(edge, join)
        }
        return map
    }

    private fun buildEdgeMetadata(edge: Edge, join: EdgeJoin): EdgeMetadata = when (join) {
        is EdgeJoin.Direct -> EdgeMetadata.Direct(
            targetTableName = edge.target.tableName,
            sourceColumnName = join.sourceColumn,
            targetColumnName = join.targetColumn,
            comment = edge.comment,
        )

        is EdgeJoin.Junction -> EdgeMetadata.Junction(
            targetTableName = edge.target.tableName,
            sourceColumnName = join.sourceColumn,
            targetColumnName = join.targetColumn,
            junctionTableName = join.junctionTable,
            junctionSourceColumnName = join.junctionSourceColumn,
            junctionTargetColumnName = join.junctionTargetColumn,
            comment = edge.comment,
        )
    }
}
