package entkt.runtime.result

/**
 * Implemented by the read and the mutation privacy-denial exceptions, so that an application can
 * handle both with one rule. It means a privacy rule returned a denial. An exception thrown inside
 * a privacy rule is not one of these.
 */
sealed interface EntPrivacyFailure
