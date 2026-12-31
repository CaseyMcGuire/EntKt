package entkt.runtime.result

import entkt.query.EntktInternal

/**
 * The result of a read of several rows, with a result for each row.
 *
 * [Completed] has one entry per selected row, in order, including rows a privacy rule denied; it
 * does not mean every entry succeeded. [Failed] means the read as a whole failed, which includes a
 * denial on a loaded edge, and holds no entries. Reading a result does no I/O.
 */
sealed interface ReadCollectionResult<out T> {
  /**
   * The query completed reliably. Framework-produced entries contain either a
   * readable root or that root's privacy denial, never the denied entity itself.
   */
  data class Completed<T>(
    val entries: List<ReadResult<T>>,
  ) : ReadCollectionResult<T> {
    /** Return the individual outcomes unchanged, without unwrapping or throwing. */
    fun entities(): List<ReadResult<T>> = entries
  }

  /** The query could not produce a reliable collection result. */
  @ConsistentCopyVisibility
  data class Failed internal constructor(
    val exception: Exception,
  ) : ReadCollectionResult<Nothing>

  companion object {
    /** Construct a framework failure; also available to opt-in test fixtures. */
    @EntktInternal
    fun failedForInternalUse(exception: Exception): ReadCollectionResult<Nothing> =
      Failed(exception)
  }

  /**
   * Return all values, or throw on any failure. Root privacy denials are combined
   * into the existing aggregate exception format in encounter order, retaining
   * duplicate denials. Any other exception is rethrown directly, not turned into
   * a privacy denial. No partial list is returned.
   */
  fun getOrThrow(): List<T> {
    val entries = when (this) {
      is Completed -> entities()
      is Failed -> throw exception
    }
    val values = ArrayList<T>(entries.size)
    val denials = mutableListOf<PrivacyDenial>()

    for (entry in entries) {
      when (entry) {
        is ReadResult.Success -> values.add(entry.value)
        is ReadResult.Failed -> {
          val exception = entry.exception
          if (exception !is EntPrivacyDeniedException || exception.origin != LoadDenialOrigin.Root) {
            throw exception
          }
          denials.addAll(exception.denials)
        }
      }
    }

    if (denials.isNotEmpty()) {
      throw EntPrivacyDeniedException(LoadDenialOrigin.Root, denials)
    }
    return values
  }
}

/**
 * The same result with each denied row replaced by a successful null, in the same place. A failure
 * of the whole read stays a failure. The nulls show that hidden rows exist and where, so consider
 * whether a client may see that.
 */
fun <T> ReadCollectionResult<T>.deniedAsNull(): ReadCollectionResult<T?> = when (this) {
  is ReadCollectionResult.Completed -> ReadCollectionResult.Completed(
    entries.map { entry ->
      when (entry) {
        is ReadResult.Success -> entry
        is ReadResult.Failed -> {
          val exception = entry.exception
          if (exception is EntPrivacyDeniedException && exception.origin == LoadDenialOrigin.Root) {
            ReadResult.Success(null)
          } else {
            entry
          }
        }
      }
    },
  )
  is ReadCollectionResult.Failed -> this
}
