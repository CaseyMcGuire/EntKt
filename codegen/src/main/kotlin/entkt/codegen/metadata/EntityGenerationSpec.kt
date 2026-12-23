package entkt.codegen.metadata

import entkt.codegen.EntitySchemaBuilder
import entkt.codegen.entityName
import entkt.runtime.driver.IdStrategy
import entkt.runtime.driver.RequiredOneConstraint
import entkt.schema.EntSchema
import entkt.schema.Field

/**
 * What the generators need to generate one entity, worked out once from its schema. They read
 * these values instead of each deriving them from the schema.
 */
internal class EntityGenerationSpec private constructor(
    /** The schema the entity was declared with, for what this spec does not hold yet. */
    val schema: EntSchema,
    /** The name of the generated entity class, and the prefix of its other generated types. */
    val entityName: String,
    /** The name of the entity's repository property on the generated client, as the schema declares it. */
    val clientName: String,
    /** The fields that are not the foreign key column of a `belongsTo` edge. */
    val nonForeignKeyFields: List<Field>,
    /** One foreign key for each `belongsTo` edge. */
    val edgeForeignKeys: List<EdgeForeignKey>,
    /** Every column of the entity's table: `id`, then the declared fields, then the foreign keys the edges add. */
    val columns: List<ColumnDescriptor>,
    /** How a new row gets its id: from the driver, from the generated code, or from the caller. */
    val idStrategy: IdStrategy,
    /** One spec for each edge, in the order the schema declares them. */
    val edges: List<EdgeGenerationSpec>,
    /** One constraint for each required `hasOne` edge. */
    val requiredOneConstraints: List<RequiredOneConstraint>,
    /** The many-to-many edges declared with `throughLink`, which get a mutator on the update draft. */
    val linkTableEdges: List<LinkTableEdge>,
    /** The indexes that get helpers on the generated `Indexes` class. */
    val indexesWithHelpers: List<IndexGenerationSpec>,
    /** Those helpers as a tree of stages, one level for each indexed column. Null when no index gets helpers. */
    val indexHelperTree: IndexPrefixNode?,
) {
    companion object {
        /** Builds the spec of a schema that has passed validation. */
        fun from(schema: EntSchema): EntityGenerationSpec =
            EntityGenerationSpec(
                schema = schema,
                entityName = schema.entityName,
                clientName = schema.clientName,
                nonForeignKeyFields = schema.nonForeignKeyFields(),
                edgeForeignKeys = EdgeForeignKey.allOf(schema),
                columns = ColumnDescriptor.allOf(schema),
                idStrategy = schema.id.toIdStrategy(),
                edges = schema.edges().map { edge -> EdgeGenerationSpec.from(edge, schema) },
                requiredOneConstraints = EntitySchemaBuilder.buildRequiredOneConstraints(schema),
                linkTableEdges = LinkTableEdge.allOf(schema),
                indexesWithHelpers = IndexGenerationSpec.allOf(schema),
                indexHelperTree = IndexPrefixNode.rootOf(schema),
            )
    }
}
