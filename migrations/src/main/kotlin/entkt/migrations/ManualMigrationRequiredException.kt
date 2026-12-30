package entkt.migrations

/** Thrown when a change needs a hand-written step and [ManualMode.FAIL] is in force. */
class ManualMigrationRequiredException(
  val ops: List<MigrationOp>,
) : RuntimeException(
  buildString {
    appendLine("Manual migration required. The following operations cannot be auto-generated:")
    for (op in ops) {
      appendLine("  - ${describeOp(op)}")
    }
    appendLine("Write a manual migration to resolve these, then re-run with ACKNOWLEDGE_AND_ADVANCE if needed.")
  },
)
