package entkt.runtime.driver

/**
 * How a single edge resolves into a join between two tables.
 *
 * Both directions of an edge use the same shape — given a row from
 * the *source* table, find target rows where
 * `target[targetColumnName] == source[sourceColumnName]`.
 *
 * Examples for `User`/`Post` (Post owns the FK as `author_id`):
 * - `User.posts`: `targetTableName=posts, sourceColumnName=id, targetColumnName=author_id`
 * - `Post.author`: `targetTableName=users, sourceColumnName=author_id, targetColumnName=id`
 *
 * Many-to-many edges set the junction fields. For `Group → users`
 * through `user_groups`:
 * - `targetTableName=users, sourceColumnName=id, targetColumnName=id`
 * - `junctionTableName=user_groups, junctionSourceColumnName=group_id,
 *    junctionTargetColumnName=user_id`
 */
data class EdgeMetadata(
    val targetTableName: String,
    val sourceColumnName: String,
    val targetColumnName: String,
    /** Junction table for M2M edges; null for direct edges. */
    val junctionTableName: String? = null,
    /** Column on the junction table that references the source. */
    val junctionSourceColumnName: String? = null,
    /** Column on the junction table that references the target. */
    val junctionTargetColumnName: String? = null,
    /** Documentation comment from the schema DSL, if any. */
    val comment: String? = null,
)
