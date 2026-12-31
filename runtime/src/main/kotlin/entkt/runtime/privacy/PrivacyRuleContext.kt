package entkt.runtime.privacy

import entkt.runtime.rule.EntRuleClient

/**
 * What every rule of one privacy check shares: the viewer the operation runs as, and the client to
 * read through. Every rule of the check receives the same instance. Privacy rules do not run under
 * a privacy bypass, so there is always a viewer.
 */
class PrivacyRuleContext<out Viewer : Any, out Client : EntRuleClient>(
  val viewerContext: ViewerContext.AsViewer<Viewer>,
  val client: Client,
) {
  /** The viewer the operation runs as. */
  val viewer: Viewer
    get() = viewerContext.viewer
}
