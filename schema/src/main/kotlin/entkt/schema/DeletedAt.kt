package entkt.schema

/**
 * A mixin that adds a nullable `deleted_at` timestamp, the schema half of soft deletion:
 *
 *     class Post : EntSchema("posts", clientName = "posts") {
 *         val softDelete = include(::DeletedAt)
 *     }
 *
 * `deletedAt` is an ordinary field: soft deletion is an update. The `ExcludeDeleted` interceptor
 * hides rows that have it set. The mixin declares no index on the column.
 */
class DeletedAt(scope: EntMixin.Scope) : EntMixin(scope) {
  val deletedAt by instant("deleted_at").nullable()
}
