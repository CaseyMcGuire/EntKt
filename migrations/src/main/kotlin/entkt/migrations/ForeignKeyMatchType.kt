package entkt.migrations

/** A foreign key's `MATCH` type. A schema's keys are always `SIMPLE`. */
enum class ForeignKeyMatchType { SIMPLE, FULL, PARTIAL }
