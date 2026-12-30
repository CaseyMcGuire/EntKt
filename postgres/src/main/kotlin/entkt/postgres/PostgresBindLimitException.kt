package entkt.postgres

/** Thrown before a statement is sent when it would bind more than PostgreSQL's limit of 65,535 parameters. */
class PostgresBindLimitException(message: String) : RuntimeException(message)
