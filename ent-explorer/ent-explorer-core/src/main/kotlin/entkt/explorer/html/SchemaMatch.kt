package entkt.explorer.html

import entkt.explorer.EntExplorerEntity

/** One row of the schema index: an entity, and the columns and edges of it that matched the search. */
internal data class SchemaMatch(
  val entity: EntExplorerEntity<*, *>,
  val matchedMembers: List<String>,
)
