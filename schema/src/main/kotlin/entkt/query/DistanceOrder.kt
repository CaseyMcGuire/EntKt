package entkt.query

/**
 * A pgvector distance-ordering term: an operator from a **closed** set (never
 * caller-supplied SQL — cf. `Predicate.Op`) and the query operand bound as a
 * parameter, never inlined.
 */
data class DistanceOrder(val operator: VectorDistanceOperator, val operand: Any)
