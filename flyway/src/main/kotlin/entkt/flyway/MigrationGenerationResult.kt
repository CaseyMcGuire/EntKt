package entkt.flyway

import entkt.migrations.MigrationOp
import java.nio.file.Path

/** Result of [FlywayMigrationWorkflow.generateNextMigrationFile]. */
sealed class MigrationGenerationResult {
    /** No schema drift detected — no migration file written. */
    data object NoChanges : MigrationGenerationResult()

    /** A migration file was written. */
    data class Written(
        val filePath: Path,
        val ops: List<MigrationOp>,
        val manual: List<MigrationOp>,
        val verification: VerificationOutcome = VerificationOutcome.NotRequested,
    ) : MigrationGenerationResult()
}
