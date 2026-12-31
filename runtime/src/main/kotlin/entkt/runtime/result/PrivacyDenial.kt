package entkt.runtime.result

/**
 * One denied root row inside [EntPrivacyDeniedException]. Identifies
 * the selected row that existed but could not be returned under the
 * current viewer.
 *
 * The key and the privacy-rule-supplied [reason] are trusted diagnostic
 * data; applications must not expose them to untrusted clients without
 * an explicit boundary mapping. The payload never contains the hydrated
 * entity or a non-key field value that LOAD privacy withheld.
 *
 * LOAD is implicit from the containing exception type, so the payload
 * does not repeat an operation enum.
 */
data class PrivacyDenial(
  val entityType: String,
  val entityKey: EntityKey,
  val reason: String,
)
