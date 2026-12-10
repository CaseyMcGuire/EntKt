package entkt.schema

/**
 * Marker interfaces for edge declarations. Each edge kind has its own
 * handle interface so that `inverse(...)` and `through(...)` can
 * restrict which property references are valid at compile time.
 *
 * Edge builder classes implement these interfaces, making the builder
 * itself the public handle stored by schema properties.
 *
 * Sealed, so every handle is an edge that a schema declared.
 */

sealed interface BelongsToHandle<Target : EntSchema>
sealed interface HasManyHandle<Target : EntSchema>
sealed interface HasOneHandle<Target : EntSchema>
sealed interface ManyToManyHandle<Target : EntSchema>
