package entkt.postgres

import entkt.migrations.FkAction

/**
 * Map a resolved [FkAction] to its SQL `ON DELETE` or `ON UPDATE` clause
 * value. A pure rendering: the migration model resolves DSL defaults — and
 * rejects SET NULL on NOT NULL columns — at normalization
 * (`resolveDslOnDelete`, `resolveDslOnUpdate`), where column nullability
 * is still in scope.
 */
internal fun FkAction.toSql(): String = when (this) {
  FkAction.CASCADE -> "CASCADE"
  FkAction.SET_NULL -> "SET NULL"
  FkAction.RESTRICT -> "RESTRICT"
  FkAction.NO_ACTION -> "NO ACTION"
  FkAction.SET_DEFAULT -> "SET DEFAULT"
}
