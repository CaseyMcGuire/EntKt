package entkt.codegen.validation

/** The outcome of validating schemas, or of applying one validation rule. */
sealed interface SchemaValidationResult {
    data object Valid : SchemaValidationResult

    /** [reasons] has one entry per problem and is never empty. */
    data class Invalid(val reasons: List<String>) : SchemaValidationResult

    companion object {
        internal fun fromReasons(reasons: List<String>): SchemaValidationResult {
            if (reasons.isEmpty()) {
                return Valid
            }
            return Invalid(reasons)
        }
    }
}
