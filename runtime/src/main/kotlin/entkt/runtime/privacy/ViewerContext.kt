package entkt.runtime.privacy

/**
 * What a generated operation runs as: either a viewer, whose access the
 * privacy rules decide, or an explicit privacy bypass.
 *
 * The context supplied to an operation is threaded through its privacy
 * checks. Scalar operations retain one context; batch-aware collection reads
 * and `createMany` likewise retain the same instance for the complete logical
 * operation rather than once per item.
 *
 * @param Viewer the application's viewer type. The runtime carries a viewer
 * and never inspects it. Generated code binds this parameter to the type named
 * by the `viewerType` code generation option, so every generated terminal
 * accepts that one type. A [PrivacyBypass] carries no viewer and is accepted
 * wherever any `ViewerContext` is.
 */
sealed interface ViewerContext<out Viewer : Any> {
  /** Run as [viewer]. Privacy rules decide what is allowed. */
  data class AsViewer<out Viewer : Any>(val viewer: Viewer) : ViewerContext<Viewer>

  /**
   * Trusted framework/application escape hatch that bypasses generated privacy
   * checks (LOAD / CREATE / UPDATE / DELETE). It does NOT bypass validation,
   * hooks, query interceptors, transactions, or database constraints. Use only
   * for seed data, migrations, validation reads, tests, and similarly explicit
   * internal operations. Created only by
   * [ViewerContext.privacyBypass_DANGEROUS]; the required [reason] forces
   * authors to say why the escape hatch is being used.
   */
  @ConsistentCopyVisibility
  data class PrivacyBypass internal constructor(val reason: String) : ViewerContext<Nothing> {
    init {
      require(reason.isNotBlank()) {
        "ViewerContext.PrivacyBypass requires a non-blank reason"
      }
    }
  }

  companion object {
    /** Construct an explicitly privileged operation context. */
    fun privacyBypass_DANGEROUS(reason: String): PrivacyBypass =
      PrivacyBypass(reason)
  }
}
