package entkt.migrations

import entkt.runtime.driver.EntitySchema
import javax.sql.DataSource

/**
 * Creates the tables of a schema set with the statements a generated migration would contain. It
 * is for tests and throwaway databases; an application's tables come from migrations.
 */
class TableCreator(
  private val dataSource: DataSource,
  private val typeMapper: TypeMapper,
  private val introspector: DatabaseIntrospector,
  private val renderer: MigrationSqlRenderer,
) {
  /**
   * Creates the tables, indexes and foreign keys that [schemas] declare and the database lacks.
   * Fails when a table that already exists differs from its schema in any other way.
   */
  fun createTables(schemas: List<EntitySchema>) {
    val desired = NormalizedSchema.fromEntitySchemas(schemas, typeMapper)
    val current = introspector.introspect(desired.tables.keys)
    val diff = SchemaDiffer().diff(desired, current)

    val changesToExistingTables = (diff.ops + diff.manual).filterNot { op -> createsSomethingMissing(op) }
    check(changesToExistingTables.isEmpty()) {
      "Existing table(s) differ from the requested schema:\n" +
        changesToExistingTables.joinToString("\n") { op -> "  - ${describeOp(op)}" } +
        "\nTableCreator only creates what is missing. Drop the table(s) or apply a migration."
    }

    dataSource.connection.use { connection ->
      connection.createStatement().use { statement ->
        for (op in diff.ops) {
          for (sql in renderer.render(op)) {
            statement.execute(sql)
          }
        }
      }
    }
  }

  private fun createsSomethingMissing(op: MigrationOp): Boolean =
    op is MigrationOp.CreateExtension ||
      op is MigrationOp.CreateTable ||
      op is MigrationOp.AddIndex ||
      op is MigrationOp.AddForeignKey
}
