package entkt.postgres

import entkt.migrations.TableCreator
import entkt.runtime.driver.EntitySchema
import javax.sql.DataSource

/** Creates the tables of a schema set in a PostgreSQL database, for tests and throwaway databases. */
object PostgresTables {
  /** Creates what [schemas] declare and the database lacks; see [TableCreator.createTables]. */
  fun create(dataSource: DataSource, schemas: List<EntitySchema>) {
    val dialect = PostgresDialect()
    val tableCreator = TableCreator(
      dataSource = dataSource,
      dialect = dialect,
      introspector = PostgresIntrospector(dataSource, dialect),
      renderer = PostgresSqlRenderer(dialect),
    )

    tableCreator.createTables(schemas)
  }
}
