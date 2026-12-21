package entkt.codegen.metadata

import entkt.codegen.entityName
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
    /** The fields that are not the backing column of a `belongsTo` edge. */
    val scalarFields: List<Field>,
    /** One foreign key for each `belongsTo` edge. */
    val edgeFks: List<EdgeFk>,
    /** The name of the runtime `IdStrategy` value for the entity's id. */
    val idStrategyName: String,
    /** One spec for each edge, in the order the schema declares them. */
    val edges: List<EdgeGenerationSpec>,
    /** The many-to-many edges declared with `throughLink`, which get a mutator on the update draft. */
    val linkTableEdges: List<HelperEligibleM2M>,
    /** The indexes that get helpers on the generated `Indexes` class. */
    val indexesWithHelpers: List<ResolvedIndex>,
    /** Those helpers as a tree of stages, one level for each indexed column. Null when no index gets helpers. */
    val indexHelperTree: IndexPrefixNode?,
) {
    companion object {
        /** Builds the spec of a schema that has passed validation. */
        fun from(schema: EntSchema): EntityGenerationSpec =
            EntityGenerationSpec(
                schema = schema,
                entityName = schema.entityName,
                scalarFields = scalarFields(schema),
                edgeFks = computeEdgeFks(schema),
                idStrategyName = idStrategyName(schema),
                edges = schema.edges().map { edge -> EdgeGenerationSpec.from(edge, schema) },
                linkTableEdges = helperEligibleM2MEdges(schema),
                indexesWithHelpers = eligibleResolvedIndexes(schema),
                indexHelperTree = indexHelperTree(schema),
            )
    }
}
