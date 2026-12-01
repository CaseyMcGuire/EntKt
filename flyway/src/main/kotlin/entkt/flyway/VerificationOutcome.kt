package entkt.flyway

/** Outcome of the optional post-generation verification step. */
enum class VerificationOutcome {
    /** Verification was not requested. */
    NotRequested,
    /** Verification ran and confirmed the migration resolves all drift. */
    Verified,
    /** Verification was skipped because manual ops require user-authored SQL. */
    SkippedManualOps,
}
