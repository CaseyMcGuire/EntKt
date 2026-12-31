package entkt.codegen.metadata

import entkt.codegen.apiName
import com.squareup.kotlinpoet.TypeName
import entkt.runtime.driver.IdStrategy
import entkt.schema.Edge
import entkt.schema.EdgeKind
import entkt.schema.EntSchema
import entkt.schema.FieldType
import entkt.schema.ManyToManyThrough

/**
 * One many-to-many edge declared with `throughLink(...)`, which gets a mutator on the generated
 * update draft. It holds everything the generators need to read and write the junction table.
 * The `ThroughLinkJunction...` validation rules make sure every such edge can be written.
 *
 * The mutator property is named for the edge's Kotlin declaration, not its target or its storage
 * name: `val tags by manyToMany<Tag>()` gives `val tags: LinkTableEdgeMutator<Long>`.
 */
internal data class LinkTableEdge(
  val edge: Edge,
  val edgeName: String,
  val mutatorPropertyName: String,
  val junctionTable: String,
  val junctionSourceColumn: String,
  val junctionTargetColumn: String,
  val targetIdType: FieldType,
  val targetIdTypeName: TypeName,
  /**
   * How the junction table's ids are made: `AUTO_INT`, `AUTO_LONG` or `CLIENT_UUID`. Validation
   * rejects `EXPLICIT`. For the first two the database makes the id; for the last the runtime makes
   * a random one.
   */
  val junctionIdStrategy: IdStrategy,
) {
  /** The name of the generated update callbacks' property that holds this edge's link table. */
  val junctionPropertyName: String
    get() = mutatorPropertyName + "Junction"

  companion object {
    /**
     * Builds one [LinkTableEdge] for each many-to-many edge of [schema] that is declared with
     * `throughLink(...)`. The list is empty when the schema has none.
     */
    fun allOf(schema: EntSchema): List<LinkTableEdge> {
      return schema.edges().mapNotNull { edge ->
        val m2m = edge.kind as? EdgeKind.ManyToMany ?: return@mapNotNull null
        val through = m2m.through as? ManyToManyThrough.LinkTable ?: return@mapNotNull null
        val join = EdgeJoin.Junction.from(edge) ?: return@mapNotNull null
        val targetId = edge.target.id
        val junction = through.junction
        LinkTableEdge(
          edge = edge,
          edgeName = edge.name,
          mutatorPropertyName = edge.apiName,
          junctionTable = join.junctionTable,
          junctionSourceColumn = join.junctionSourceColumn,
          junctionTargetColumn = join.junctionTargetColumn,
          targetIdType = targetId.type,
          targetIdTypeName = targetId.type.toTypeName(),
          junctionIdStrategy = junction.id.toIdStrategy(),
        )
      }
    }
  }
}
