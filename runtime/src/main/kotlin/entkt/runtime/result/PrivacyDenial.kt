package entkt.runtime.result

/**
 * One denied row of an [EntPrivacyDeniedException]: its key and the rule's [reason]. Both are for
 * diagnostics; do not show them to untrusted clients. It never holds the entity or a field value.
 */
data class PrivacyDenial(
  val entityType: String,
  val entityKey: EntityKey,
  val reason: String,
)
