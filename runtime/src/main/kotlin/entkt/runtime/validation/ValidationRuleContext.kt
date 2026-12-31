package entkt.runtime.validation

import entkt.runtime.rule.EntRuleClient
import entkt.runtime.privacy.ViewerContext

/**
 * What every rule of one validation check shares: the client to read through. Every rule of the
 * check receives the same instance.
 */
class ValidationRuleContext<out Client : EntRuleClient>(
  val client: Client,
) {
  /** Explicit privileged context for reads performed while validating invariants. */
  val readViewerContext: ViewerContext.PrivacyBypass
    get() = VALIDATION_READ_VIEWER_CONTEXT

  private companion object {
    val VALIDATION_READ_VIEWER_CONTEXT: ViewerContext.PrivacyBypass =
      ViewerContext.privacyBypass_DANGEROUS("validation read")
  }
}
