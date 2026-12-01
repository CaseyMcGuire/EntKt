package entkt.flyway

import entkt.migrations.MigrationOp

/**
 * Result of [FlywayMigrationWorkflow.detectSchemaDrift]. Reports schema drift
 * between the Flyway-migrated shadow database and the desired entkt
 * schemas without writing any files.
 */
data class SchemaDriftResult(
    val ops: List<MigrationOp>,
    val manual: List<MigrationOp>,
) {
    val hasDrift: Boolean get() = ops.isNotEmpty() || manual.isNotEmpty()
}
