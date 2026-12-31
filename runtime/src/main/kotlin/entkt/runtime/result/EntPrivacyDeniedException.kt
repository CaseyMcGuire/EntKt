package entkt.runtime.result

/**
 * A LOAD privacy rule denied a read. [origin] says whether the denied row was one the read selected
 * itself or one reached through a loaded edge; one exception never holds both. [denials] has one
 * entry for a single read, one per denied row for a collection, and the first denied target for a
 * loaded edge.
 *
 * It reveals that a row exists and was denied, which a null result does not. Do not show that, or
 * the keys and reasons, to untrusted clients. It never holds an entity or a field value.
 */
class EntPrivacyDeniedException(
  val origin: LoadDenialOrigin,
  val denials: List<PrivacyDenial>,
) : EntException(
  "LOAD denied for ${denials.size} ${denials.singleOrNull()?.entityType ?: "entities"}",
), EntPrivacyFailure {
  init {
    require(denials.isNotEmpty()) {
      "EntPrivacyDeniedException requires at least one denial"
    }
  }
}
