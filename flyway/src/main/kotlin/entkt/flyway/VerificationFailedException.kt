package entkt.flyway

import entkt.migrations.MigrationOp
import entkt.migrations.describeOp

/**
 * Thrown when verification fails — the generated migration did not
 * bring the shadow database to the desired schema state.
 */
class VerificationFailedException(
    val remainingOps: List<MigrationOp>,
    val remainingManual: List<MigrationOp>,
) : RuntimeException(
    buildString {
        appendLine("Verification failed: generated migration did not resolve all schema drift.")
        if (remainingOps.isNotEmpty()) {
            appendLine("Remaining auto ops:")
            for (op in remainingOps) appendLine("  - ${describeOp(op)}")
        }
        if (remainingManual.isNotEmpty()) {
            appendLine("Remaining manual ops:")
            for (op in remainingManual) appendLine("  - ${describeOp(op)}")
        }
    },
)
