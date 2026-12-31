package entkt.runtime.result

/**
 * Validation rejected the mutation. Always
 * [MutationWriteState.NotPersisted] by construction — validation runs
 * before persistence. [violations] is never empty.
 */
class EntValidationException(
  val entityType: String,
  val operation: EntOperation,
  val violations: List<ValidationViolation>,
) : EntMutationException(
  MutationWriteState.NotPersisted,
  "Validation failed on $entityType",
) {
  init {
    require(violations.isNotEmpty()) {
      "EntValidationException requires at least one violation"
    }
  }
}
