package entkt.runtime.result

/**
 * A batch rule did not return one decision for each item it was given. [expectedSize] is the
 * number of items and [actualSize] the number of decisions, or null when the result was null.
 * [invalidDecisionIndex] is a position that held no valid decision. [foreignBatchResult] means the
 * decisions came from another call's batch.
 */
class EntBatchRuleContractException(
  val lifecycle: String,
  val expectedSize: Int,
  val actualSize: Int?,
  val invalidDecisionIndex: Int? = null,
  val foreignBatchResult: Boolean = false,
) : EntException(
  when {
    foreignBatchResult ->
      "Batch rule contract violation for $lifecycle: decisions belong to a different rule batch"
    actualSize == null ->
      "Batch rule contract violation for $lifecycle: expected $expectedSize decisions but received null"
    invalidDecisionIndex == null ->
      "Batch rule contract violation for $lifecycle: expected $expectedSize decisions but received $actualSize"
    else ->
      "Batch rule contract violation for $lifecycle: invalid decision at index $invalidDecisionIndex"
  },
) {
  init {
    require(lifecycle.isNotBlank()) { "lifecycle must not be blank" }
    require(expectedSize >= 0) { "expectedSize must not be negative" }
    require(actualSize == null || actualSize >= 0) { "actualSize must not be negative" }
    require(
      when {
        foreignBatchResult -> actualSize != null && invalidDecisionIndex == null
        actualSize == null -> invalidDecisionIndex == null
        invalidDecisionIndex != null ->
          actualSize == expectedSize && invalidDecisionIndex in 0 until expectedSize
        else -> actualSize != expectedSize
      },
    ) {
      "batch-rule contract diagnostics describe contradictory states"
    }
  }
}
