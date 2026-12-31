package entkt.runtime.validation

/**
 * Legacy standalone representation of one or more invalid validation
 * decisions. Generated mutation terminals do not throw this type; they return
 * `MutationResult.Failed(EntValidationException)` with the canonical
 * validation payload.
 */
class ValidationException(
  val entity: String,
  val violations: List<ValidationDecision.Invalid>,
) : RuntimeException(
  "Validation failed on $entity: ${violations.joinToString("; ") { it.message }}",
)
