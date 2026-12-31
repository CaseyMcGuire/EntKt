package entkt.postgres

/** A rendered SQL statement plus its positional parameters, in placeholder order. */
internal data class PreparedSql(val sql: String, val params: List<Param>)
