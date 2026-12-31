package entkt.runtime.result

/** A one-shot mutation was configured or executed after a terminal had consumed it. */
class EntMutationAlreadyConsumedException(
  val operation: EntOperation,
  val attemptedAction: String,
) : EntException(
  "Cannot $attemptedAction: $operation mutation has already been consumed",
) {
  init {
    require(attemptedAction.isNotBlank()) { "attemptedAction must not be blank" }
  }
}
