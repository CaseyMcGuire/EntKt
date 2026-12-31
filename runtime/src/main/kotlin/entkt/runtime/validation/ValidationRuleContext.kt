package entkt.runtime.validation

import entkt.runtime.rule.EntRuleClient
import entkt.runtime.privacy.ViewerContext

/**
 * State shared by every item and rule in one validation evaluation phase.
 *
 * Generated lifecycle item types contain only per-item state. The
 * validation-capable [client] lives here so scalar and batch rules receive the
 * same item shape. The framework passes the exact same instance to every rule
 * in that phase.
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
