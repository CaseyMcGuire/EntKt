package entkt.runtime.privacy

import entkt.runtime.rule.EntRuleClient

/**
 * State shared by every item and reached rule in one privacy evaluation phase.
 *
 * Generated lifecycle item types contain only per-item state. The operation's
 * captured [viewerContext] and privacy-capable [client] live here so scalar
 * and batch rules receive the same item shape. The framework passes the exact
 * same instance to every reached rule in that phase.
 *
 * Privacy rules are never evaluated for a privacy bypass, so [viewerContext]
 * is always the [ViewerContext.AsViewer] the operation was given.
 *
 * `Viewer` is the application's viewer type. Rules read it through [viewer],
 * and generated rule aliases bind it.
 */
class PrivacyRuleContext<out Viewer : Any, out Client : EntRuleClient>(
  val viewerContext: ViewerContext.AsViewer<Viewer>,
  val client: Client,
) {
  /** The viewer the operation runs as. */
  val viewer: Viewer
    get() = viewerContext.viewer
}
