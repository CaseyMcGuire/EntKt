package entkt.explorer

import entkt.runtime.driver.EntitySchema
import entkt.runtime.privacy.ViewerContext

/**
 * How the explorer reads one entity. The generated implementation goes through the entity's
 * repository, so privacy rules, interceptors and soft-delete filters apply as they do in the app.
 */
interface EntExplorerEntity<Viewer : Any, C : Any> {
  /** Runtime schema metadata (columns, edges, indexes) for schema pages. */
  val schema: EntitySchema

  /** Human-facing name, e.g. `"User"`. */
  val displayName: String

  /**
   * Stable route segment: the generated entity name in lower camel case
   * (`User` -> `user`, `StudyAsset` -> `studyAsset`).
   */
  val routeName: String

  val columns: List<EntExplorerColumn>

  val edges: List<EntExplorerEdge>

  /**
   * One page of rows. When a privacy rule denies any row of the page, the result is an empty page
   * marked as filtered, with `hasNext` null, so that page links do not reveal how many rows were
   * denied. Throws [EntExplorerBadRequestException] for a filter or order the entity cannot use.
   */
  fun list(
    client: C,
    viewerContext: ViewerContext<Viewer>,
    request: EntExplorerListRequest,
  ): EntExplorerListResult

  /**
   * One row by its route id string, or null when the id does not parse,
   * the row does not exist, or privacy denies it — identical not-found
   * behavior in all three cases, so the explorer discloses nothing about
   * existence.
   */
  fun get(client: C, viewerContext: ViewerContext<Viewer>, id: String): EntExplorerRow?
}
