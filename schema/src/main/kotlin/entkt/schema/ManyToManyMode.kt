package entkt.schema

/**
 * How a many-to-many relationship is written: `throughLink(...)` (a plain link table) or
 * `throughEntity(...)` (the junction is an entity of its own).
 */
@PublishedApi
internal enum class ManyToManyMode { LINK, ENTITY }
