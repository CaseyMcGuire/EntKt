package entkt.schema

/** The junction of a many-to-many edge, and how the relationship is written. */
sealed interface ManyToManyThrough {
  /** The junction schema, such as `PostTag` for `Post.tags`. The edge's target, `Tag`, is on the edge. */
  val junction: EntSchema

  /**
   * Junction edge name pointing at the source schema (the schema
   * declaring the `manyToMany`).
   */
  val sourceEdge: String

  /**
   * Junction edge name pointing at the M2M target schema (the type
   * parameter of `manyToMany<Target>`).
   */
  val targetEdge: String

  data class LinkTable(
    override val junction: EntSchema,
    override val sourceEdge: String,
    override val targetEdge: String,
  ) : ManyToManyThrough

  data class ThroughEntity(
    override val junction: EntSchema,
    override val sourceEdge: String,
    override val targetEdge: String,
  ) : ManyToManyThrough
}
