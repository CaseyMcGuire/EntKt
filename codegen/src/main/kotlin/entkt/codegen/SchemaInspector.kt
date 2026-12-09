package entkt.codegen

import entkt.codegen.metadata.columnMetadataFor
import entkt.codegen.metadata.computeEdgeFks
import entkt.codegen.metadata.findInverseEdge
import entkt.codegen.metadata.idStrategyName
import entkt.codegen.metadata.indexableColumnMap
import entkt.codegen.query.indexHelperPathsByName
import entkt.runtime.driver.ForeignKeyRef
import entkt.schema.EdgeKind
import entkt.schema.EntSchema
import entkt.schema.ManyToManyThrough
import entkt.schema.OnDelete
import entkt.schema.OnUpdate

/**
 * Shared schema inspection layer. Validates and explains the resolved
 * relational shape of a schema graph without requiring a live database
 * or running codegen.
 */
object SchemaInspector {

    /** Validate the schema graph. See [SchemaValidator.validate]. */
    fun validate(schemas: List<EntSchema>): ValidationResult = SchemaValidator.validate(schemas)

    /**
     * Build a normalized, inspectable view of the schema graph.
     * Runs the full validation path first — if the schema graph is
     * invalid, throws rather than rendering a misleading output.
     * Schemas do not need to be pre-finalized.
     */
    fun explain(schemas: List<EntSchema>): ExplainedSchemaGraph {
        val validation = validate(schemas)
        if (!validation.valid) {
            error(
                "Schema validation failed:\n" +
                    validation.errors.joinToString("\n") { "  - $it" },
            )
        }
        val schemaToEntityName = schemas.associate { it to it.entityName }
        val explainedSchemas = schemas.map { schema ->
            explainSchema(schema.entityName, schema, schemaToEntityName)
        }
        return ExplainedSchemaGraph(explainedSchemas)
    }

    /**
     * Filter an explained graph to only schemas whose schema name or table
     * name contains [filter] (case-insensitive). Returns the full graph
     * if [filter] is null or blank.
     */
    fun filter(graph: ExplainedSchemaGraph, filter: String?): ExplainedSchemaGraph {
        if (filter.isNullOrBlank()) return graph
        val lower = filter.lowercase()
        val filtered = graph.schemas.filter {
            it.entityName.lowercase().contains(lower) ||
                it.tableName.lowercase().contains(lower)
        }
        return ExplainedSchemaGraph(filtered)
    }

    /**
     * Render an [ExplainedSchemaGraph] as human-readable text matching the
     * format described in the schema-validation explain feature.
     */
    fun renderText(graph: ExplainedSchemaGraph): String {
        return graph.schemas.joinToString("\n") { renderSchemaText(it) }
    }

    /**
     * Render an [ExplainedSchemaGraph] as deterministic JSON suitable for
     * golden tests, tooling, and editor integrations.
     */
    fun renderJson(graph: ExplainedSchemaGraph): String {
        val sb = StringBuilder()
        sb.appendLine("{")
        sb.appendLine("  \"schemas\": [")
        for ((i, schema) in graph.schemas.withIndex()) {
            renderSchemaJson(sb, schema, indent = "    ")
            if (i < graph.schemas.lastIndex) sb.appendLine(",") else sb.appendLine()
        }
        sb.appendLine("  ]")
        sb.append("}")
        return sb.toString()
    }

    private fun explainSchema(
        entityName: String,
        schema: EntSchema,
        schemaToEntityName: Map<EntSchema, String>,
    ): ExplainedSchema {
        val id = ExplainedId(
            type = schema.id.type,
            strategy = idStrategyName(schema),
        )

        // Use the resolved column metadata so that edge-driven modifiers
        // (e.g. belongsTo().field(handle).uniqueIndex()) are reflected on the
        // backing field rather than only on the raw field declaration.
        val columns = columnMetadataFor(schema, schemaToEntityName)
        val columnByName = columns.associateBy { it.name }

        val fields = schema.fields().map { field ->
            val resolved = columnByName.getValue(field.name)
            ExplainedField(
                name = field.name,
                apiName = field.apiName,
                type = field.type,
                nullable = resolved.nullable,
                unique = resolved.unique,
                immutable = field.immutable,
                sensitive = field.sensitive,
                default = formatDefault(field.default),
                comment = field.comment,
            )
        }

        val foreignKeys = buildForeignKeys(schema, schemaToEntityName)
        val edges = buildEdges(schema, schemaToEntityName)
        val indexes = buildIndexes(schema, schemaToEntityName)

        return ExplainedSchema(
            entityName = entityName,
            clientName = schema.clientName,
            tableName = schema.tableName,
            id = id,
            fields = fields,
            foreignKeys = foreignKeys,
            edges = edges,
            indexes = indexes,
        )
    }

    /**
     * Build FK entries from belongsTo edges. Each belongsTo edge owns
     * exactly one explicitly named FK column, optionally backed by `.field(handle)`.
     */
    private fun buildForeignKeys(
        schema: EntSchema,
        schemaToEntityName: Map<EntSchema, String>,
    ): List<ExplainedForeignKey> {
        return schema.edges().mapNotNull { edge ->
            val bt = edge.kind as? EdgeKind.BelongsTo ?: return@mapNotNull null
            val explicitField = bt.field
            val fkColumn = bt.column
            val nullable = if (explicitField != null) {
                schema.fields().first { it.name == explicitField }.nullable
            } else {
                !bt.required
            }
            val effectiveOnDelete = bt.onDelete
                ?: if (nullable) OnDelete.SET_NULL else OnDelete.NO_ACTION
            val effectiveOnUpdate = bt.onUpdate ?: OnUpdate.NO_ACTION
            ExplainedForeignKey(
                column = fkColumn,
                propertyName = computeEdgeFks(schema, schemaToEntityName)
                    .first { it.edgeName == edge.name }.propertyName,
                targetTable = edge.target.tableName,
                targetColumn = "id",
                nullable = nullable,
                onDelete = effectiveOnDelete.name,
                onUpdate = effectiveOnUpdate.name,
                sourceEdge = edge.name,
                sourceEdgeApiName = edge.apiName,
                constraintName = foreignKeyConstraintName(schema.tableName, fkColumn, bt.constraintName),
            )
        }
    }

    private fun buildEdges(
        schema: EntSchema,
        schemaToEntityName: Map<EntSchema, String>,
    ): List<ExplainedEdge> {
        return schema.edges().map { edge ->
            val targetName = schemaToEntityName.getValue(edge.target)
            when (val kind = edge.kind) {
                is EdgeKind.BelongsTo -> {
                    val fkColumn = kind.column
                    val inverse = findInverseEdge(edge, schema)
                    ExplainedEdge(
                        name = edge.name,
                        apiName = edge.apiName,
                        kind = "belongsTo",
                        targetSchema = targetName,
                        fkColumn = fkColumn,
                        inverse = inverse?.name,
                        inverseApiName = inverse?.apiName,
                        comment = edge.comment,
                    )
                }
                is EdgeKind.HasMany -> {
                    val inverse = findInverseEdge(edge, schema)
                    ExplainedEdge(
                        name = edge.name,
                        apiName = edge.apiName,
                        kind = "hasMany",
                        targetSchema = targetName,
                        inverse = inverse?.name,
                        inverseApiName = inverse?.apiName,
                        comment = edge.comment,
                    )
                }
                is EdgeKind.HasOne -> {
                    val inverse = findInverseEdge(edge, schema)
                    ExplainedEdge(
                        name = edge.name,
                        apiName = edge.apiName,
                        kind = "hasOne",
                        targetSchema = targetName,
                        inverse = inverse?.name,
                        inverseApiName = inverse?.apiName,
                        comment = edge.comment,
                    )
                }
                is EdgeKind.ManyToMany -> {
                    val through = kind.through
                    val junctionTable = through.junction.tableName
                    // Surface the concrete write API: every throughLink edge
                    // exposes add/remove/set, while throughEntity edges are
                    // mutated through their junction repositories.
                    val writeHelpers = when (through) {
                        is ManyToManyThrough.LinkTable -> listOf("add", "remove", "set")
                        is ManyToManyThrough.ThroughEntity -> null
                    }
                    ExplainedEdge(
                        name = edge.name,
                        apiName = edge.apiName,
                        kind = "manyToMany",
                        targetSchema = targetName,
                        through = ExplainedThrough(
                            junctionTable = junctionTable,
                            sourceEdge = through.sourceEdge,
                            sourceEdgeApiName = junctionEdgeApiName(through.junction, through.sourceEdge),
                            targetEdge = through.targetEdge,
                            targetEdgeApiName = junctionEdgeApiName(through.junction, through.targetEdge),
                            writeHelpers = writeHelpers,
                        ),
                        comment = edge.comment,
                    )
                }
            }
        }
    }

    /**
     * Format a field default for display. Enum constants use [Enum.name]
     * rather than [toString] so that custom toString overrides don't
     * produce a value that diverges from what codegen/runtime emit.
     */
    private fun formatDefault(value: Any?): String? {
        if (value == null) return null
        if (value is Enum<*>) return value.name
        return value.toString()
    }

    /** Declaration name of the junction edge with this storage name. */
    private fun junctionEdgeApiName(junction: EntSchema, storageName: String): String =
        junction.edges().first { it.name == storageName }.apiName

    private fun buildIndexes(
        schema: EntSchema,
        schemaToEntityName: Map<EntSchema, String>,
    ): List<ExplainedIndex> {
        val idxColMap = indexableColumnMap(schema, schemaToEntityName)
        // Generated helper access paths keyed by raw (pre-normalization)
        // index name, so explain output can advertise the index-helper
        // surface. Empty for ineligible indexes.
        val helperPaths = indexHelperPathsByName(schema, schemaToEntityName)
        val explicit = schema.indexes().map { idx ->
            ExplainedIndex(
                name = normalizeIdentifier(idx.name),
                columns = idx.fields.map { idxColMap.getValue(it) },
                unique = idx.unique,
                where = idx.where,
                helpers = helperPaths[idx.name] ?: emptyList(),
            )
        }

        // The Postgres driver emits CREATE UNIQUE INDEX idx_<table>_<col>_unique
        // for every non-PK unique column. Include these so the explain output
        // shows all indexes that will actually be emitted.
        val table = schema.tableName
        val columns = columnMetadataFor(schema, schemaToEntityName)
        val synthesized = columns
            .filter { it.unique && !it.primaryKey }
            .map { col ->
                val rawName = "idx_${table}_${col.name}_unique"
                ExplainedIndex(
                    name = normalizeIdentifier(rawName),
                    columns = listOf(col.name),
                    unique = true,
                    helpers = helperPaths[rawName] ?: emptyList(),
                )
            }

        return explicit + synthesized
    }

    // ── Text rendering ──────────────────────────────────────────────

    private fun renderSchemaText(schema: ExplainedSchema): String {
        val sb = StringBuilder()
        sb.appendLine("Schema: ${schema.entityName}")
        sb.appendLine("Client: ${schema.clientName}")
        sb.appendLine("Table: ${schema.tableName}")
        sb.appendLine("Id: ${schema.id.type} (${schema.id.strategy})")

        if (schema.fields.isNotEmpty()) {
            sb.appendLine()
            sb.appendLine("Fields:")
            val rows = schema.fields.map { field ->
                val attrs = buildList {
                    if (field.nullable) add("NULL") else add("NOT NULL")
                    if (field.immutable) add("immutable")
                    if (field.sensitive) add("sensitive")
                    if (field.unique) add("unique")
                    if (field.default != null) add("DEFAULT ${field.default}")
                }.joinToString(", ")
                listOf(field.apiName, field.name, field.type.name, attrs)
            }
            sb.append(renderTable(listOf("API", "Column", "Type", "Attributes"), rows))
        }

        if (schema.foreignKeys.isNotEmpty()) {
            sb.appendLine()
            sb.appendLine("Foreign Keys:")
            val rows = schema.foreignKeys.map { fk ->
                listOf(
                    fk.column,
                    "${fk.targetTable}.${fk.targetColumn}",
                    if (fk.nullable) "NULL" else "NOT NULL",
                    fk.onDelete,
                    fk.onUpdate,
                    fk.sourceEdge,
                    fk.constraintName,
                )
            }
            sb.append(
                renderTable(
                    listOf("Column", "References", "Nullable", "On Delete", "On Update", "Source Edge", "Constraint"),
                    rows,
                ),
            )
        }

        if (schema.edges.isNotEmpty()) {
            sb.appendLine()
            sb.appendLine("Edges:")
            val rows = schema.edges.map { edge ->
                val detail = buildString {
                    if (edge.fkColumn != null) append("fk=${edge.fkColumn}")
                    if (edge.inverse != null) {
                        if (isNotEmpty()) append(", ")
                        val api = edge.inverseApiName
                        if (api != null && api != edge.inverse) {
                            append("inverse=$api (storage ${edge.inverse})")
                        } else {
                            append("inverse=${edge.inverse}")
                        }
                    }
                    if (edge.through != null) {
                        val t = edge.through
                        if (isNotEmpty()) append(", ")
                        append("through=${t.junctionTable}(${t.sourceEdgeApiName}, ${t.targetEdgeApiName})")
                        if (t.writeHelpers != null) {
                            append(", helpers=[${t.writeHelpers.joinToString(", ")}]")
                        }
                    }
                }
                listOf(edge.apiName, edge.name, edge.kind, edge.targetSchema, detail)
            }
            sb.append(renderTable(listOf("API", "Storage", "Kind", "Target", "Details"), rows))
        }

        if (schema.indexes.isNotEmpty()) {
            sb.appendLine()
            sb.appendLine("Indexes:")
            val rows = schema.indexes.map { idx ->
                val cols = idx.columns.joinToString(", ")
                val attrs = buildList {
                    if (idx.unique) add("unique")
                    if (idx.where != null) add("WHERE ${idx.where}")
                }.joinToString(", ")
                listOf(idx.name, "($cols)", attrs)
            }
            sb.append(renderTable(listOf("Name", "Columns", "Attributes"), rows))

            val withHelpers = schema.indexes.filter { it.helpers.isNotEmpty() }
            if (withHelpers.isNotEmpty()) {
                sb.appendLine()
                sb.appendLine("Index helpers:")
                for (idx in withHelpers) {
                    sb.appendLine("  ${idx.name}:")
                    for (path in idx.helpers) sb.appendLine("    $path")
                }
            }
        }

        sb.appendLine()
        return sb.toString()
    }

    private fun renderTable(headers: List<String>, rows: List<List<String>>): String {
        val colCount = headers.size
        // Sanitize cell contents: escape | and replace newlines so they
        // don't break the markdown table structure.
        val sanitized = rows.map { row ->
            row.map { cell -> cell.replace("|", "\\|").replace("\n", " ").replace("\r", "") }
        }
        val widths = IntArray(colCount) { col ->
            maxOf(headers[col].length, sanitized.maxOfOrNull { it[col].length } ?: 0)
        }

        val sb = StringBuilder()
        // Header
        sb.append("| ")
        for (col in 0 until colCount) {
            if (col > 0) sb.append(" | ")
            sb.append(headers[col].padEnd(widths[col]))
        }
        sb.appendLine(" |")
        // Separator
        sb.append("|")
        for (col in 0 until colCount) {
            sb.append("-")
            sb.append("-".repeat(widths[col]))
            sb.append("-|")
        }
        sb.appendLine()
        // Rows
        for (row in sanitized) {
            sb.append("| ")
            for (col in 0 until colCount) {
                if (col > 0) sb.append(" | ")
                sb.append(row[col].padEnd(widths[col]))
            }
            sb.appendLine(" |")
        }
        return sb.toString()
    }

    // ── JSON rendering ─────────────────────────────────────────────

    private fun renderSchemaJson(sb: StringBuilder, schema: ExplainedSchema, indent: String) {
        sb.appendLine("$indent{")
        sb.appendLine("$indent  \"entityName\": ${jsonString(schema.entityName)},")
        sb.appendLine("$indent  \"clientName\": ${jsonString(schema.clientName)},")
        sb.appendLine("$indent  \"tableName\": ${jsonString(schema.tableName)},")
        sb.appendLine("$indent  \"id\": { \"type\": ${jsonString(schema.id.type.name)}, \"strategy\": ${jsonString(schema.id.strategy)} },")

        // Fields
        sb.appendLine("$indent  \"fields\": [")
        for ((i, f) in schema.fields.withIndex()) {
            val comma = if (i < schema.fields.lastIndex) "," else ""
            sb.append("$indent    { \"name\": ${jsonString(f.name)}, \"apiName\": ${jsonString(f.apiName)}, \"type\": ${jsonString(f.type.name)}, \"nullable\": ${f.nullable}")
            if (f.unique) sb.append(", \"unique\": true")
            if (f.immutable) sb.append(", \"immutable\": true")
            if (f.sensitive) sb.append(", \"sensitive\": true")
            if (f.default != null) sb.append(", \"default\": ${jsonString(f.default)}")
            if (f.comment != null) sb.append(", \"comment\": ${jsonString(f.comment)}")
            sb.appendLine(" }$comma")
        }
        sb.appendLine("$indent  ],")

        // Foreign Keys
        sb.appendLine("$indent  \"foreignKeys\": [")
        for ((i, fk) in schema.foreignKeys.withIndex()) {
            val comma = if (i < schema.foreignKeys.lastIndex) "," else ""
            sb.appendLine("$indent    { \"column\": ${jsonString(fk.column)}, \"targetTable\": ${jsonString(fk.targetTable)}, \"targetColumn\": ${jsonString(fk.targetColumn)}, \"nullable\": ${fk.nullable}, \"onDelete\": ${jsonString(fk.onDelete)}, \"onUpdate\": ${jsonString(fk.onUpdate)}, \"propertyName\": ${jsonString(fk.propertyName)}, \"sourceEdge\": ${jsonString(fk.sourceEdge)}, \"sourceEdgeApiName\": ${jsonString(fk.sourceEdgeApiName)}, \"constraintName\": ${jsonString(fk.constraintName)} }$comma")
        }
        sb.appendLine("$indent  ],")

        // Edges
        sb.appendLine("$indent  \"edges\": [")
        for ((i, e) in schema.edges.withIndex()) {
            val comma = if (i < schema.edges.lastIndex) "," else ""
            sb.append("$indent    { \"name\": ${jsonString(e.name)}, \"apiName\": ${jsonString(e.apiName)}, \"kind\": ${jsonString(e.kind)}, \"targetSchema\": ${jsonString(e.targetSchema)}")
            if (e.fkColumn != null) sb.append(", \"fkColumn\": ${jsonString(e.fkColumn)}")
            if (e.inverse != null) sb.append(", \"inverse\": ${jsonString(e.inverse)}")
            if (e.inverseApiName != null) sb.append(", \"inverseApiName\": ${jsonString(e.inverseApiName)}")
            if (e.through != null) {
                sb.append(", \"through\": { \"junctionTable\": ${jsonString(e.through.junctionTable)}, \"sourceEdge\": ${jsonString(e.through.sourceEdge)}, \"sourceEdgeApiName\": ${jsonString(e.through.sourceEdgeApiName)}, \"targetEdge\": ${jsonString(e.through.targetEdge)}, \"targetEdgeApiName\": ${jsonString(e.through.targetEdgeApiName)}")
                if (e.through.writeHelpers != null) {
                    val helpers = e.through.writeHelpers.joinToString(", ") { jsonString(it) }
                    sb.append(", \"writeHelpers\": [$helpers]")
                }
                sb.append(" }")
            }
            if (e.comment != null) sb.append(", \"comment\": ${jsonString(e.comment)}")
            sb.appendLine(" }$comma")
        }
        sb.appendLine("$indent  ],")

        // Indexes
        sb.appendLine("$indent  \"indexes\": [")
        for ((i, idx) in schema.indexes.withIndex()) {
            val comma = if (i < schema.indexes.lastIndex) "," else ""
            val cols = idx.columns.joinToString(", ") { jsonString(it) }
            sb.append("$indent    { \"name\": ${jsonString(idx.name)}, \"columns\": [$cols], \"unique\": ${idx.unique}")
            if (idx.where != null) sb.append(", \"where\": ${jsonString(idx.where)}")
            if (idx.helpers.isNotEmpty()) {
                val helpers = idx.helpers.joinToString(", ") { jsonString(it) }
                sb.append(", \"helpers\": [$helpers]")
            }
            sb.appendLine(" }$comma")
        }
        sb.appendLine("$indent  ]")

        sb.append("$indent}")
    }

    private fun jsonString(value: String): String {
        val sb = StringBuilder(value.length + 2)
        sb.append('"')
        for (ch in value) {
            when (ch) {
                '\\' -> sb.append("\\\\")
                '"' -> sb.append("\\\"")
                '\n' -> sb.append("\\n")
                '\r' -> sb.append("\\r")
                '\t' -> sb.append("\\t")
                '\b' -> sb.append("\\b")
                '\u000C' -> sb.append("\\f")
                else -> if (ch.code < 0x20) {
                    sb.append("\\u")
                    sb.append(ch.code.toString(16).padStart(4, '0'))
                } else {
                    sb.append(ch)
                }
            }
        }
        sb.append('"')
        return sb.toString()
    }

    /**
     * The name of the foreign key on [column] of [table]: [declaredName], or the default,
     * shortened the way the database stores it.
     */
    private fun foreignKeyConstraintName(table: String, column: String, declaredName: String?): String {
        val constraintName = declaredName ?: ForeignKeyRef.defaultConstraintName(table, column)
        return normalizeIdentifier(constraintName)
    }
}
