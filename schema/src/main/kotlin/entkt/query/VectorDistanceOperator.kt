package entkt.query

/** pgvector distance operators. [sql] is the operator token spliced into ORDER BY. */
enum class VectorDistanceOperator(val sql: String) {
  L2("<->"),
  Cosine("<=>"),
  /** pgvector's `<#>` is **negative** inner product (so `.asc()` is most-similar-first). */
  NegInnerProduct("<#>"),
}
