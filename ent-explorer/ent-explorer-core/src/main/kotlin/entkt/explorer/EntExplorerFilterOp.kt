package entkt.explorer

enum class EntExplorerFilterOp(val token: String, val needsValue: Boolean) {
  EQ("eq", true),
  NEQ("neq", true),
  GT("gt", true),
  GTE("gte", true),
  LT("lt", true),
  LTE("lte", true),
  CONTAINS("contains", true),
  PREFIX("prefix", true),
  SUFFIX("suffix", true),
  IS_NULL("isnull", false),
  NOT_NULL("notnull", false),
  ;

  companion object {
    fun fromToken(token: String): EntExplorerFilterOp? =
      entries.firstOrNull { it.token == token }
  }
}
