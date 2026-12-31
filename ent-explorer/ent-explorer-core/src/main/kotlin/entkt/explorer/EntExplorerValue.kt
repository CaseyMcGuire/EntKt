package entkt.explorer

/**
 * One rendered cell. Sensitive columns arrive with [redacted] = true and no
 * [display] — the generated adapter never materializes the value into the
 * row, and it deliberately does not disclose null-ness either ([isNull] is
 * false for redacted cells).
 */
data class EntExplorerValue(
  val column: String,
  val display: String?,
  val isNull: Boolean,
  val redacted: Boolean,
) {
  companion object {
    fun of(column: String, display: String?): EntExplorerValue =
      EntExplorerValue(column, display, isNull = display == null, redacted = false)

    fun redacted(column: String): EntExplorerValue =
      EntExplorerValue(column, display = null, isNull = false, redacted = true)
  }
}
