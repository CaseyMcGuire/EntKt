package entkt.runtime.mutation

import entkt.runtime.driver.ColumnMetadata

/**
 * Whether a mutation assigns a field. `Unset` means it does not, and the write leaves the column
 * alone. `Set(value)` assigns the value; for a nullable field `Set(null)` clears it, which is not
 * the same as `Unset`. Hook states and the update patches that rules receive are made of these.
 */
sealed interface FieldPatch<out T> {
  data object Unset : FieldPatch<Nothing>
  data class Set<T>(val value: T) : FieldPatch<T>
}

/**
 * Resolve a patch entry against a fallback. Returns the patched value
 * when the entry is `Set` (including `Set(null)` for nullable fields),
 * or [fallback] when the entry is `Unset`. Generated update code uses
 * this to build the after-state candidate by folding the effective
 * patch onto the loaded `before` row.
 */
fun <T> FieldPatch<T>.orElse(fallback: T): T = when (this) {
  is FieldPatch.Set -> value
  FieldPatch.Unset -> fallback
}

/** Displays the assignment state while masking every [FieldPatch.Set] value, including null. */
fun FieldPatch<*>.toRedactedString(): String = when (this) {
  FieldPatch.Unset -> "Unset"
  is FieldPatch.Set<*> -> "Set(value=${ColumnMetadata.REDACTED_VALUE})"
}
