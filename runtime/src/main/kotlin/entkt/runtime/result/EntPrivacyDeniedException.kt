package entkt.runtime.result

/**
 * LOAD privacy denied a read. [origin] identifies whether the
 * terminal's root selection ([LoadDenialOrigin.Root]) or a selected-edge target
 * ([LoadDenialOrigin.SelectedEdgePath]) produced the denial. One exception never
 * mixes both: collection root denials are retained per entry, while selected-edge
 * denial fails the entire graph. [denials] is never empty: a singular read carries
 * exactly one keyed denial, a strict collection projection carries one per
 * denied root row in encountered query order, and a strict selected-edge denial carries exactly
 * the first denied target.
 *
 * This exception proves more than `Success(null)`: it says a selected
 * row existed and was denied. Applications must not expose that
 * distinction — or the key and reason payloads — to untrusted clients
 * without an explicit boundary mapping. The payload never contains
 * hydrated entities or non-key field values.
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
