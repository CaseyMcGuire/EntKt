package entkt.runtime.privacy

/**
 * What an operation runs as: a viewer, whose access the privacy rules decide, or an explicit privacy
 * bypass. One context is used for the whole operation, including every item of a batch.
 *
 * `Viewer` is the application's viewer type, which the runtime carries and never inspects.
 */
sealed interface ViewerContext<out Viewer : Any> {
  /** Run as [viewer]. Privacy rules decide what is allowed. */
  data class AsViewer<out Viewer : Any>(val viewer: Viewer) : ViewerContext<Viewer>

  /**
   * Skips the privacy rules. It does not skip validation, hooks, interceptors or database
   * constraints. It is for seed data, migrations, tests and other internal work, and is created only
   * by [ViewerContext.privacyBypass_DANGEROUS], which requires a [reason].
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
