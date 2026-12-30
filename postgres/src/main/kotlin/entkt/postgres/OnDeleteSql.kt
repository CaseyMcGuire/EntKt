package entkt.postgres

import entkt.migrations.ForeignKeyAction

/**
 * The SQL `ON DELETE` or `ON UPDATE` clause value of a [ForeignKeyAction]. The action is already
 * resolved: `DatabaseSchema.fromEntitySchemas` applies the defaults and rejects SET NULL on a
 * required column.
 */
internal fun ForeignKeyAction.toSql(): String = when (this) {
  ForeignKeyAction.CASCADE -> "CASCADE"
  ForeignKeyAction.SET_NULL -> "SET NULL"
  ForeignKeyAction.RESTRICT -> "RESTRICT"
  ForeignKeyAction.NO_ACTION -> "NO ACTION"
  ForeignKeyAction.SET_DEFAULT -> "SET DEFAULT"
}
