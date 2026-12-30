package entkt.integrationtest

import entkt.codegen.EntitySchemaBuilder
import entkt.codegen.SchemaCollector
import entkt.integrationtest.ent.EntClient
import entkt.integrationtest.schema.Article
import entkt.migrations.DatabaseSchema
import entkt.postgres.PostgresTypeMapper
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals

class GeneratedSchemasMatchMigrationSchemasTest {
  @Test
  fun `the generated SCHEMAS describe the same tables as the schemas that migrations are generated from`() {
    val schemaClasspath = File(Article::class.java.protectionDomain.codeSource.location.toURI())
    val schemas = SchemaCollector(listOf(schemaClasspath)).collectSchemas()
    val typeMapper = PostgresTypeMapper()
    val migrationSchemas = EntitySchemaBuilder.buildEntitySchemas(schemas)
    val migrationTables = DatabaseSchema.fromEntitySchemas(migrationSchemas, typeMapper).tables
    val generatedTables = DatabaseSchema.fromEntitySchemas(EntClient.SCHEMAS, typeMapper).tables

    assertEquals(migrationTables.keys, generatedTables.keys)
    for ((tableName, migrationTable) in migrationTables) {
      assertEquals(migrationTable, generatedTables.getValue(tableName), tableName)
    }
  }
}
