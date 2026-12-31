package entkt.runtime.privacy

/**
 * Legacy standalone representation of a denied privacy decision. Generated
 * data terminals do not throw this type: singular reads and individual collection
 * entries use `ReadResult.Failed(EntPrivacyDeniedException)`, while mutations return
 * `MutationResult.Failed(EntMutationPrivacyDeniedException)`.
 */
class PrivacyDeniedException(
  val entity: String,
  val operation: PrivacyOperation,
  val reason: String,
) : RuntimeException("$operation denied on $entity: $reason")
