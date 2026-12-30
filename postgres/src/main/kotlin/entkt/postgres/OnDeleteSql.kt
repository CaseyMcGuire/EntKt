package entkt.postgres

import entkt.migrations.ForeignKeyAction

/**
 * Map a resolved [ForeignKeyAction] to its SQL `ON DELETE` or `ON UPDATE` clause
 * value. A pure rendering: the migration model resolves DSL defaults — and
 * rejects SET NULL on NOT NULL columns — at normalization
 * (`resolveDslOnDelete`, `resolveDslOnUpdate`), where column nullability
 * is still in scope.
 */
internal fun ForeignKeyAction.toSql(): String = when (this) {
  ForeignKeyAction.CASCADE -> "CASCADE"
  ForeignKeyAction.SET_NULL -> "SET NULL"
  ForeignKeyAction.RESTRICT -> "RESTRICT"
  ForeignKeyAction.NO_ACTION -> "NO ACTION"
  ForeignKeyAction.SET_DEFAULT -> "SET DEFAULT"
}
