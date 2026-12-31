package entkt.flyway

/**
 * Configuration for the disposable Docker-backed shadow database used
 * by the Flyway migration workflow. A fresh container is started for
 * each workflow invocation and destroyed when it completes, so there
 * is no persistent database to accidentally wipe.
 */
data class ShadowDockerConfig(
  /**
   * The Docker image of the PostgreSQL container. The default includes pgvector, which a schema
   * with a vector column needs and other schemas do not notice. Override it for another
   * PostgreSQL version.
   */
  val image: String = "pgvector/pgvector:pg16",
  /** Database name to create inside the container. */
  val databaseName: String = "entkt_shadow",
  /** Postgres user. */
  val user: String = "postgres",
  /** Postgres password. */
  val password: String = "postgres",
)
