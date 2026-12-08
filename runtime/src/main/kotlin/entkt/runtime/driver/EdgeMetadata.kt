package entkt.runtime.driver

/** How a single edge resolves into a join from a source table to a target table. */
sealed interface EdgeMetadata {
    val targetTableName: String
    val sourceColumnName: String
    val targetColumnName: String

    /** Documentation comment from the schema DSL, if any. */
    val comment: String?

    /**
     * The tables join on one pair of columns: given a source row, the target rows
     * are those where `target[targetColumnName] == source[sourceColumnName]`.
     * Both directions of a foreign key use this shape.
     *
     * Examples for `User`/`Post` (Post owns the FK as `author_id`):
     * - `User.posts`: `targetTableName=posts, sourceColumnName=id, targetColumnName=author_id`
     * - `Post.author`: `targetTableName=users, sourceColumnName=author_id, targetColumnName=id`
     */
    data class Direct(
        override val targetTableName: String,
        override val sourceColumnName: String,
        override val targetColumnName: String,
        override val comment: String? = null,
    ) : EdgeMetadata

    /**
     * A many-to-many edge: the tables join through [junctionTableName]. A junction
     * row pairs the source row whose [sourceColumnName] equals its
     * [junctionSourceColumnName] with the target row whose [targetColumnName]
     * equals its [junctionTargetColumnName].
     *
     * Example for `Group → users` through `user_groups`:
     * `targetTableName=users, sourceColumnName=id, targetColumnName=id,
     * junctionTableName=user_groups, junctionSourceColumnName=group_id,
     * junctionTargetColumnName=user_id`
     */
    data class Junction(
        override val targetTableName: String,
        override val sourceColumnName: String,
        override val targetColumnName: String,
        val junctionTableName: String,
        val junctionSourceColumnName: String,
        val junctionTargetColumnName: String,
        override val comment: String? = null,
    ) : EdgeMetadata
}
