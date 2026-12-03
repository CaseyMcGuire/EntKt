package entkt.schema

/**
 * Referential action applied when a referenced row is deleted.
 *
 * Used on `belongsTo` edge declarations to control the FK `ON DELETE` clause:
 * ```kotlin
 * val owner by belongsTo<Owner>("owner_id").onDelete(OnDelete.CASCADE)
 * ```
 *
 * An edge with no `.onDelete(...)` uses [NO_ACTION] when it is required and [SET_NULL] when
 * it is nullable.
 */
enum class OnDelete {
    /** Delete the child row when the parent is deleted. */
    CASCADE,
    /** Set the FK column to NULL when the parent is deleted. Only valid on nullable edges. */
    SET_NULL,
    /** Like [NO_ACTION], but one statement cannot delete the parent and insert the same key again. */
    RESTRICT,
    /** Prevent deletion of the parent while children exist. This is what a bare `REFERENCES` means. */
    NO_ACTION,
}
