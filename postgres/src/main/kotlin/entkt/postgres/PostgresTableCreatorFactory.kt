package entkt.postgres

import entkt.migrations.TableCreator
import javax.sql.DataSource

/** Builds a [TableCreator] for a PostgreSQL database. */
object PostgresTableCreatorFactory {
  fun create(dataSource: DataSource): TableCreator {
    val typeMapper = PostgresTypeMapper()

    return TableCreator(
      dataSource = dataSource,
      typeMapper = typeMapper,
      introspector = PostgresIntrospector(dataSource, typeMapper),
      renderer = PostgresSqlRenderer(typeMapper),
    )
  }
}
