package entkt.runtime.result

/**
 * Marker for framework-classified privacy denials. Implemented by both
 * read and mutation denial exceptions so application boundaries can
 * apply one non-disclosure policy without erasing their distinct
 * payloads or mutation write-state information.
 *
 * This means a privacy rule returned a denial decision. An exception
 * thrown by privacy-rule application code is an unexpected operational
 * failure and does not implement this interface.
 */
sealed interface EntPrivacyFailure
