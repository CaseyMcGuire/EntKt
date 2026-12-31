package entkt.postgres

/**
 * A PostgreSQL array bound as one parameter, for `= ANY(?)`. It is bound with `setArray`:
 * [PostgresValueCodec.bind] handles single values only.
 */
internal class PgTypedArray(val typeName: String, val elements: Array<Any?>)
