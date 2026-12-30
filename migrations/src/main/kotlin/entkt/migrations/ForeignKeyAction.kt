package entkt.migrations

/** A foreign key's `ON DELETE` or `ON UPDATE` action. Only a live key can have `SET_DEFAULT`. */
enum class ForeignKeyAction { NO_ACTION, RESTRICT, CASCADE, SET_NULL, SET_DEFAULT }
