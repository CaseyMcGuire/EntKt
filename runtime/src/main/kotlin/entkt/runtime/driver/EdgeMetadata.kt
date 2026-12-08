package entkt.runtime.driver

/**
 * How a single edge resolves into a join between two tables.
 *
 * Both directions of an edge use the same shape — given a row from
 * the *source* table, find target rows where
 * `target[targetColumn] == source[sourceColumn]`.
 *
 * Examples for `User`/`Post` (Post owns the FK as `author_id`):
 * - `User.posts`: `targetTable=posts, sourceColumn=id, targetColumn=author_id`
 * - `Post.author`: `targetTable=users, sourceColumn=author_id, targetColumn=id`
 *
 * Many-to-many edges set the junction fields. For `Group → users`
 * through `user_groups`:
 * - `targetTable=users, sourceColumn=id, targetColumn=id`
 * - `junctionTable=user_groups, junctionSourceColumn=group_id,
 *    junctionTargetColumn=user_id`
 */
data class EdgeMetadata(
    val targetTable: String,
    val sourceColumn: String,
    val targetColumn: String,
    /** Junction table for M2M edges; null for direct edges. */
    val junctionTable: String? = null,
    /** Column on the junction table that references the source. */
    val junctionSourceColumn: String? = null,
    /** Column on the junction table that references the target. */
    val junctionTargetColumn: String? = null,
    /** Documentation comment from the schema DSL, if any. */
    val comment: String? = null,
)
