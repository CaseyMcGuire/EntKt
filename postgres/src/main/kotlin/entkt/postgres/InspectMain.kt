package entkt.postgres

import entkt.codegen.EntitySchemaBuilder
import entkt.codegen.ExplainedSchemaGraph
import entkt.codegen.SchemaCollector
import entkt.codegen.SchemaInspector
import entkt.codegen.validation.SchemaValidationResult
import entkt.migrations.MigrationOp
import entkt.migrations.DatabaseSchema
import entkt.schema.EntSchema
import java.io.File

/**
 * Entry point of the `validateEntSchemas` and `explainEntSchemas` tasks. It finds the schema
 * classes on the classpath and hands them to [SchemaInspector].
 *
 * - `validate` prints the validation results.
 * - `explain [--format=text|json|sql]` prints the explained schemas.
 *
 * It exits with 1 on a validation error or when it finds no schema.
 */
fun main(args: Array<String>) {
  val mode = args.firstOrNull() ?: "validate"
  val format = args.firstOrNull { it.startsWith("--format=") }
    ?.removePrefix("--format=")
    ?: "text"
  val filter = args.firstOrNull { it.startsWith("--filter=") }
    ?.removePrefix("--filter=")

  val classpath = System.getProperty("java.class.path")
    .split(File.pathSeparator)
    .map { File(it) }
  val schemas = try {
    SchemaCollector(classpath).collectSchemas()
  } catch (e: Exception) {
    System.err.println("Schema collection failed:")
    System.err.println("  - ${e.message ?: e}")
    System.exit(1)
    return
  }
  if (schemas.isEmpty()) {
    System.err.println("No EntSchema classes found on the classpath")
    System.exit(1)
    return
  }

  when (mode) {
    "validate" -> {
      val result = SchemaInspector.validate(schemas)
      if (result is SchemaValidationResult.Invalid) {
        System.err.println("Schema validation failed:")
        for (reason in result.reasons) {
          System.err.println("  - $reason")
        }
        System.exit(1)
      } else {
        println("Schema validation passed (${schemas.size} schemas)")
      }
    }
    "explain" -> {
      val validation = SchemaInspector.validate(schemas)
      if (validation is SchemaValidationResult.Invalid) {
        System.err.println("Schema validation failed:")
        for (reason in validation.reasons) {
          System.err.println("  - $reason")
        }
        System.exit(1)
        return
      }
      val graph = SchemaInspector.filter(SchemaInspector.explain(schemas), filter)
      when (format) {
        "text" -> print(SchemaInspector.renderText(graph))
        "json" -> println(SchemaInspector.renderJson(graph))
        "sql" -> renderSql(graph, schemas, filtered = !filter.isNullOrBlank())
        else -> {
          System.err.println("Unknown format: $format (expected 'text', 'json', or 'sql')")
          System.exit(1)
        }
      }
    }
    else -> {
      System.err.println("Unknown mode: $mode (expected 'validate' or 'explain')")
      System.exit(1)
    }
  }
}

/**
 * The explained schemas as DDL: every table first, then the indexes, then the foreign keys, so
 * that a table exists before another refers to it. When [filtered] is true the output can refer
 * to tables it leaves out, and starts with a warning that it cannot be run as it is.
 */
private fun renderSql(graph: ExplainedSchemaGraph, schemas: List<EntSchema>, filtered: Boolean) {
  if (filtered) {
    println("-- NOTE: --filter is active; output may reference tables not shown here.")
    println("-- This is a partial DDL excerpt, not a runnable migration.")
    println()
  }
  val matchingTables = graph.schemas.map { it.tableName }.toSet()
  val entitySchemas = EntitySchemaBuilder.buildEntitySchemas(schemas)
  val dialect = PostgresDialect()
  val renderer = PostgresSqlRenderer(dialect)
  val declaredSchema = DatabaseSchema.fromEntitySchemas(entitySchemas, dialect)

  val tables = entitySchemas.mapNotNull { es ->
    if (es.tableName !in matchingTables) return@mapNotNull null
    val table = declaredSchema.tables[es.tableName] ?: return@mapNotNull null
    val name = graph.schemas.firstOrNull { it.tableName == es.tableName }?.entityName ?: es.tableName
    name to table
  }

  for ((name, table) in tables) {
    println("-- Schema: $name")
    println()
    for (stmt in renderer.render(MigrationOp.CreateTable(table))) {
      println("$stmt;")
    }
    println()
  }
  for ((_, table) in tables) {
    for (idx in table.indexes) {
      for (stmt in renderer.render(MigrationOp.AddIndex(table.name, idx))) {
        println("$stmt;")
      }
    }
  }
  for ((_, table) in tables) {
    for (fk in table.foreignKeys) {
      for (stmt in renderer.render(MigrationOp.AddForeignKey(table.name, fk))) {
        println("$stmt;")
      }
    }
  }
}
