package entkt.runtime.validation

/**
 * What one validation rule decided: [Valid], or [Invalid] with a message. Every rule runs whatever
 * the others decided, and all the [Invalid] results go into one `EntValidationException`.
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
