package entkt.postgres

import entkt.schema.OnUpdate

/**
 * Map an [OnUpdate] action (or null) to its SQL `ON UPDATE` clause value.
 * When the action is null, none is declared, which is `NO ACTION`.
 */
internal fun OnUpdate?.toSql(columnNullable: Boolean): String = when (this) {
    OnUpdate.CASCADE -> "CASCADE"
    OnUpdate.SET_NULL -> {
        require(columnNullable) {
            "ON UPDATE SET NULL is invalid on a NOT NULL column"
        }
        "SET NULL"
    }
    OnUpdate.RESTRICT -> "RESTRICT"
    OnUpdate.NO_ACTION -> "NO ACTION"
    null -> "NO ACTION"
}
