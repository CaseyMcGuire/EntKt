package entkt.runtime.result

import entkt.query.EntktInternal

/**
 * The result of a read of one row, or of one row of a collection read.
 *
 * `Success(null)` means there is no such row. [Failed] means the read gave neither a value nor
 * that answer; a row that a LOAD rule denied is `Failed(EntPrivacyDeniedException(...))`. Reading a
 * result, with [getOrThrow] or [visibleOrNull], does no I/O.
 */
sealed interface ReadResult<out T> {
  /** The read completed reliably; [value] is the declared payload. */
  data class Success<T>(val value: T) : ReadResult<T>

  /**
   * The read gave neither a value nor a definite absence. [exception] is the exception that
   * occurred, or one entkt created, such as [EntPrivacyDeniedException]. Only entkt creates one.
   */
  @ConsistentCopyVisibility
  data class Failed internal constructor(
    val exception: Exception,
  ) : ReadResult<Nothing>

  companion object {
    /**
     * Builds a [Failed] for generated code, which cannot reach the internal constructor. A test may
     * opt in to build one for a `Failed` branch.
     */
    @EntktInternal
    fun failedForInternalUse(
      exception: Exception,
    ): ReadResult<Nothing> = Failed(exception)
  }

  /**
   * Return the successful value — preserving its declared nullability,
   * so authoritative absence remains `null` — or throw the stored
   * exception directly. Framework-created exceptions retain their
   * structured diagnostics as payloads; there is no wrapper.
   */
  fun getOrThrow(): T = when (this) {
    is Success<T> -> value
    is Failed -> throw exception
  }
}

/**
 * Turns a denial of the row itself into a successful null, and leaves everything else as it is:
 *
 * ```text
 * Success(value)                                        -> Success(value)
 * Success(null)                                         -> Success(null)
 * Failed(EntPrivacyDeniedException(Root, ...))          -> Success(null)
 * Failed(EntPrivacyDeniedException(SelectedEdgePath))   -> unchanged
 * Failed(otherException)                                -> unchanged
 * ```
 *
 * It does no I/O. The denial's details are dropped. Collection reads use [deniedAsNull].
 */
fun <T : Any> ReadResult<T?>.visibleOrNull(): ReadResult<T?> = when (this) {
  is ReadResult.Success -> this
  is ReadResult.Failed -> {
    val e = exception
    if (e is EntPrivacyDeniedException && e.origin is LoadDenialOrigin.Root) {
      ReadResult.Success(null)
    } else {
      this
    }
  }
}
