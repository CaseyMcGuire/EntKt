package entkt.schema

/**
 * Referential action applied when the key of a referenced row changes.
 *
 * Used on `belongsTo` edge declarations to control the FK `ON UPDATE` clause:
 * ```kotlin
 * val owner by belongsTo<Owner>("owner_id").onUpdate(OnUpdate.CASCADE)
 * ```
 *
 * An edge with no `.onUpdate(...)` uses [NO_ACTION].
 */
enum class OnUpdate {
    /** Update the FK column of the child rows to the parent's new key. */
    CASCADE,
    /** Set the FK column to NULL when the parent's key changes. Only valid on nullable FK columns. */
    SET_NULL,
    /** Like [NO_ACTION], but one statement cannot change the parent's key and insert the old key again. */
    RESTRICT,
    /** Prevent changing the parent's key while children reference it. This is what a bare `REFERENCES` means. */
    NO_ACTION,
}
