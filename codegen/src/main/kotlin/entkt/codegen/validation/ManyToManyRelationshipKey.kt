package entkt.codegen.validation

/**
 * Identifies one many-to-many relationship: the junction and its two junction edges, in no
 * order, so a declaration from either side gets the same key.
 */
internal data class ManyToManyRelationshipKey(
    val junctionEntityName: String,
    val junctionEdgeNames: Set<String>,
)
