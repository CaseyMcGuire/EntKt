package entkt.runtime.privacy

import entkt.runtime.rule.EntRuleClient

/**
 * A privacy rule that looks only at the viewer and the client, not at the item. One such rule can
 * be registered for several entities and operations. It runs once per item, in order, and its
 * decision is not reused for the next item.
 */
fun interface ContextPrivacyRule<in Viewer : Any, in Client : EntRuleClient> : PrivacyRule<Viewer, Client, Any?> {
  @JvmSuppressWildcards
  fun run(context: PrivacyRuleContext<Viewer, Client>): PrivacyDecision

  /** Ignore the item and reuse the ordinary scalar rule's ordered batch evaluation. */
  @JvmSuppressWildcards
  override fun run(context: PrivacyRuleContext<Viewer, Client>, item: Any?): PrivacyDecision =
    run(context)
}
