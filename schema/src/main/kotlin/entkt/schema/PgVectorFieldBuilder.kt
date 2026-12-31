package entkt.schema

/**
 * The builder of a `pgvector` column. It has `.nullable()`, `.immutable()`, `.sensitive()` and
 * `.comment()`, and no uniqueness or default. The generated property is a `PgVector`.
 */
class PgVectorFieldBuilder internal constructor(name: String) :
  FieldBuilder<PgVectorFieldBuilder, FloatArray>(name, FieldType.PGVECTOR)
