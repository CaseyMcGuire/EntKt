package entkt.runtime.validation

/**
 * The result of evaluating a single validation rule.
 *
 * - [Valid] — the rule passes.
 * - [Invalid] — the rule fails with a message and optional field/code.
 *
 * Unlike privacy rules, there is no `Continue` — every rule runs
 * regardless of prior results. Generated mutation pipelines collect all
 * [Invalid] results into an `EntValidationException` carried by
 * `MutationResult.Failed`.
 */
@MustUseReturnValues
sealed interface ValidationDecision {
  data object Valid : ValidationDecision
  data class Invalid(
    val message: String,
    val field: String? = null,
    val code: String? = null,
  ) : ValidationDecision
}
