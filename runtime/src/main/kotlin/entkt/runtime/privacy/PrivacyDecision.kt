package entkt.runtime.privacy

/**
 * The result of evaluating a single privacy rule.
 *
 * - [Allow] — stop evaluation and permit the operation.
 * - [Continue] — defer to the next rule in the list.
 * - [Deny] — stop evaluation and reject the operation.
 */
@MustUseReturnValues
sealed interface PrivacyDecision {
  data object Allow : PrivacyDecision
  data object Continue : PrivacyDecision
  data class Deny(val reason: String) : PrivacyDecision
}
