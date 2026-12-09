package entkt.codegen

import entkt.codegen.manifest.findMemberCollisions
import entkt.codegen.manifest.formatMemberCollisionDiagnostic
import entkt.codegen.metadata.ColumnDescriptor
import entkt.codegen.metadata.columnMetadataFor
import entkt.codegen.metadata.idStrategyName
import entkt.codegen.metadata.resolveEdgeJoin
import entkt.codegen.metadata.resolveM2MEdgeJoin
import entkt.codegen.metadata.scalarFields
import entkt.codegen.query.indexHelperTree
import entkt.runtime.driver.findConstraintNameClashes
import entkt.schema.EdgeKind
import entkt.schema.EntSchema
import entkt.schema.Index
import entkt.schema.ManyToManyThrough
import entkt.schema.OnDelete

/** The checks that decide whether a set of schemas is valid for code generation and migrations. */
object SchemaValidator {

    /** PostgreSQL NAMEDATALEN - 1: identifiers beyond this are silently truncated. */
    private const val MAX_IDENTIFIER_BYTES = 63

    /**
     * Members the generated clients always declare. A schema's `clientName` becomes a property
     * on `EntClient`, so it cannot be one of these. Kept in step with `ClientGenerator` by hand.
     */
    private val FIXED_CLIENT_MEMBERS: Set<String> = setOf(
        "SCHEMAS", "checkReadExecution", "checkTransactionRequirement", "config",
        "defaultRelationshipLocking", "defaultUpdateConsistency",
        "delegate", "driver", "entityInterceptors", "global", "hookClientScopeForInternalUse",
        "hooks", "hooksConfig", "interceptors", "interceptorsConfig", "mutations", "policies",
        "policiesConfig", "readOnlyClient", "recordTransactionMutationFailure",
        "transactionCoordinator",
        "transactionExecutionGuard", "transactionExecutionToken", "transactionRequirement",
        "withTransaction",
    )

    /**
     * Kotlin names that generated code may write without an import. Generated files share a
     * package with the entity classes, and a same-package class outranks Kotlin's default
     * imports, so an entity named `Int` would shadow `kotlin.Int` there and the output would not
     * compile. The set is deliberately wider than what generated code writes today: rejecting a
     * name costs a rename, missing one costs compiler errors in generated code.
     * [parseViewerType] rejects the same names for the viewer type.
     */
    internal val SHADOWABLE_KOTLIN_NAMES = setOf(
        "Any", "Boolean", "Byte", "ByteArray", "Char", "Comparable", "Double",
        "Exception", "Float", "IllegalArgumentException", "IllegalStateException",
        "Int", "JvmOverloads", "List", "Long", "Map", "MutableList", "MutableMap",
        "MutableSet", "Nothing", "OptIn", "Pair", "Regex", "RegexOption", "Set",
        "Short", "String", "Suppress", "Throwable", "Unit",
    )

    /** The generated client file declares these types, so a schema class cannot use their names. */
    private val RESERVED_CLIENT_TYPE_NAMES = setOf("EntTransactionClient", "EntClientScope")

    /** Returns every validation error in [schemas]. */
    fun validate(schemas: List<EntSchema>): ValidationResult {
        val errors = findErrors(schemas)
        return ValidationResult(valid = errors.isEmpty(), errors = errors)
    }

    /** Throws one error listing every validation problem when [schemas] are not valid. */
    internal fun validateOrThrow(schemas: List<EntSchema>) {
        val errors = findErrors(schemas)
        if (errors.isNotEmpty()) {
            error(
                "Schema validation failed:\n" +
                    errors.joinToString("\n") { "  - $it" },
            )
        }
    }

    private fun findErrors(schemas: List<EntSchema>): List<String> {
        // The first three steps stop validation when they fail: every later check needs named
        // schemas whose edges point at each other.
        val anonymousSchemaErrors = findAnonymousSchemaErrors(schemas)
        if (anonymousSchemaErrors.isNotEmpty()) {
            return anonymousSchemaErrors
        }
        val finalizationErrors = finalizeSchemas(schemas)
        if (finalizationErrors.isNotEmpty()) {
            return finalizationErrors
        }
        val edgeTargetErrors = findEdgeTargetErrors(schemas)
        if (edgeTargetErrors.isNotEmpty()) {
            return edgeTargetErrors
        }

        val errors = mutableListOf<String>()
        errors.addAll(findDuplicateNameErrors(schemas))
        errors.addAll(findRelationNameErrors(schemas))
        errors.addAll(findManyToManyOrientationErrors(schemas))
        errors.addAll(findThroughLinkJunctionErrors(schemas))

        val schemasWithErrors = mutableSetOf<EntSchema>()
        for (schema in schemas) {
            val schemaErrors = findSchemaErrors(schema)
            if (schemaErrors.isNotEmpty()) {
                schemasWithErrors.add(schema)
            }
            errors.addAll(schemaErrors)
        }
        for (schema in schemas) {
            val hasEarlierError = schema in schemasWithErrors
            errors.addAll(findMemberCollisionErrors(schema, hasEarlierError))
        }

        errors.addAll(findClientNameErrors(schemas))
        errors.addAll(findShadowedKotlinTypeNameErrors(schemas))
        errors.addAll(findReservedClientTypeNameErrors(schemas))
        return errors
    }

    private fun findAnonymousSchemaErrors(schemas: List<EntSchema>): List<String> {
        val hasAnonymousSchema = schemas.any { schema -> schema::class.simpleName == null }
        if (hasAnonymousSchema) {
            return listOf(ANONYMOUS_SCHEMA_ERROR)
        }
        return emptyList()
    }

    private fun findMemberCollisionErrors(schema: EntSchema, hasEarlierError: Boolean): List<String> {
        try {
            val collisions = findMemberCollisions(schema)
            return collisions.map { collision -> formatMemberCollisionDiagnostic(collision) }
        } catch (e: Exception) {
            // A schema that already has an error most likely fails here for the same reason.
            if (hasEarlierError) {
                return emptyList()
            }
            return listOf("${schema.entityName}: the generated members could not be listed: ${e.message ?: e}")
        }
    }

    private fun findSchemaErrors(schema: EntSchema): List<String> {
        val columns = try {
            columnMetadataFor(schema)
        } catch (e: Exception) {
            // Nothing else about this schema can be checked without its columns.
            return listOf(e.message ?: e.toString())
        }

        val errors = mutableListOf<String>()
        errors.addAll(findIdentifierLengthErrors(schema, columns))
        errors.addAll(findEdgeJoinErrors(schema))
        errors.addAll(findIndexHelperErrors(schema))
        // Constraint names are checked only for a schema that is otherwise valid, so an earlier
        // error is not reported twice.
        if (errors.isEmpty()) {
            errors.addAll(findConstraintNameErrors(schema))
        }
        return errors
    }

    /**
     * Only table and column names are checked: index and constraint names are shortened by
     * normalizeIdentifier, but a truncated table or column name never matches its declaration again.
     */
    private fun findIdentifierLengthErrors(schema: EntSchema, columns: List<ColumnDescriptor>): List<String> {
        val kindAndIdentifierPairs = listOf("table" to schema.tableName) + columns.map { column -> "column" to column.name }
        val errors = mutableListOf<String>()
        for ((kind, identifier) in kindAndIdentifierPairs) {
            val byteCount = identifier.toByteArray(Charsets.UTF_8).size
            if (byteCount > MAX_IDENTIFIER_BYTES) {
                errors.add(
                    "${schema.entityName}: $kind name '$identifier' is $byteCount bytes, but PostgreSQL silently " +
                        "truncates identifiers longer than $MAX_IDENTIFIER_BYTES bytes (quoted or not). " +
                        "The truncated name would permanently desynchronize the migration differ from " +
                        "the database — shorten the name.",
                )
            }
        }
        return errors
    }

    /** Resolves each edge's join only to report the ones that cannot be resolved. */
    private fun findEdgeJoinErrors(schema: EntSchema): List<String> {
        val errors = mutableListOf<String>()
        for (edge in schema.edges()) {
            try {
                if (edge.kind is EdgeKind.ManyToMany) {
                    resolveM2MEdgeJoin(edge, schema)
                } else {
                    resolveEdgeJoin(edge, schema)
                }
            } catch (e: Exception) {
                errors.add(e.message ?: e.toString())
            }
        }
        return errors
    }

    /** Builds the index-helper tree only to report the name collisions that would fail generation. */
    private fun findIndexHelperErrors(schema: EntSchema): List<String> {
        try {
            indexHelperTree(schema)
            return emptyList()
        } catch (e: Exception) {
            return listOf(e.message ?: e.toString())
        }
    }

    /** Constraint names are checked on the entity schema that the migration path builds. */
    private fun findConstraintNameErrors(schema: EntSchema): List<String> {
        try {
            val entitySchema = buildEntitySchema(schema.entityName, schema)
            val clashes = entitySchema.findConstraintNameClashes(::normalizeIdentifier)
            return clashes.map { clash -> "${schema.entityName}: $clash" }
        } catch (e: Exception) {
            return listOf(e.message ?: e.toString())
        }
    }

    /** These checks span schemas, so they cannot live in the per-schema generated-member manifest. */
    private fun findClientNameErrors(schemas: List<EntSchema>): List<String> = buildList {
        for (schema in schemas.filter { it.clientName in FIXED_CLIENT_MEMBERS }) {
            add(
                "schema '${schema.entityName}' declares clientName = '${schema.clientName}', which collides " +
                    "with a fixed member of the generated client. Choose another clientName.",
            )
        }

        // Two schemas with one clientName would declare the same property twice on every generated client.
        for ((prop, group) in schemas.groupBy { it.clientName }.filterValues { it.size > 1 }) {
            add(
                "schemas ${group.joinToString(", ") { "'${it.entityName}'" }} all declare " +
                    "clientName = '$prop'",
            )
        }
    }

    private fun findShadowedKotlinTypeNameErrors(schemas: List<EntSchema>): List<String> = buildList {
        for (schema in schemas.filter { it.entityName in SHADOWABLE_KOTLIN_NAMES }) {
            add(
                "schema '${schema.entityName}' is named after the Kotlin declaration '${schema.entityName}', which " +
                    "generated sources in the same package reference through default imports; the " +
                    "entity class would shadow it and make the generated code uncompilable. Rename " +
                    "the schema class.",
            )
        }
    }

    private fun findReservedClientTypeNameErrors(schemas: List<EntSchema>): List<String> = buildList {
        for (schema in schemas.filter { it.entityName in RESERVED_CLIENT_TYPE_NAMES }) {
            add("Schema name '${schema.entityName}' collides with a reserved generated client capability type")
        }
    }

    /**
     * Finds edges whose target is not one of [schemas]. That happens when a schema that was
     * finalized earlier, alongside other instances, is passed in with fresh ones.
     */
    private fun findEdgeTargetErrors(schemas: List<EntSchema>): List<String> {
        val errors = mutableListOf<String>()
        val instanceSet = schemas.toSet()
        for (schema in schemas) {
            for (edge in schema.edges()) {
                if (edge.target !in instanceSet) {
                    errors.add(
                        "Edge '${edge.apiName}' (storage '${edge.name}') on schema '${schema.entityName}' " +
                            "resolved to a target " +
                            "instance not in the current schema set — this typically means a " +
                            "pre-finalized schema was mixed with freshly-constructed peers. " +
                            "Pass all schemas unfinalized so they are finalized together.",
                    )
                }
                val m2m = edge.kind as? EdgeKind.ManyToMany
                if (m2m != null && m2m.through.junction !in instanceSet) {
                    errors.add(
                        "Edge '${edge.apiName}' (storage '${edge.name}') on schema '${schema.entityName}' " +
                            "has a ManyToMany junction " +
                            "schema instance (table '${m2m.through.junction.tableName}') not in the " +
                            "current schema set — this typically means a pre-finalized schema was " +
                            "mixed with a freshly-constructed junction. Pass all schemas unfinalized " +
                            "so they are finalized together.",
                    )
                }
            }
        }
        return errors
    }

    private fun findDuplicateNameErrors(schemas: List<EntSchema>): List<String> {
        val errors = mutableListOf<String>()
        val byName = schemas.groupBy { it.entityName }
        for ((name, group) in byName) {
            if (group.size > 1) {
                val tables = group.joinToString(", ") { it.tableName }
                errors.add("Multiple schemas share the name '$name' (tables: $tables) — schema class names must be unique")
            }
        }
        val byTable = schemas.groupBy { it.tableName }
        for ((table, group) in byTable) {
            if (group.size > 1) {
                val names = group.joinToString(", ") { it.entityName }
                errors.add("Multiple schemas map to table '$table': $names")
            }
        }
        return errors
    }

    /**
     * PostgreSQL keeps tables and indexes in one namespace, so an index name can collide with a
     * table name or with an index on another table.
     */
    private fun findRelationNameErrors(schemas: List<EntSchema>): List<String> {
        val errors = mutableListOf<String>()
        val relationOwners = mutableMapOf<String, String>()
        for (schema in schemas) {
            relationOwners[schema.tableName] = "table '${schema.entityName}'"
        }
        for (schema in schemas) {
            val table = schema.tableName
            val indexes: List<Index>
            val columns: List<ColumnDescriptor>
            try {
                indexes = schema.indexes()
                columns = columnMetadataFor(schema)
            } catch (e: Exception) {
                // findSchemaErrors reports why this schema's indexes or columns cannot be resolved.
                continue
            }
            for (idx in indexes) {
                val prev = relationOwners.put(idx.name, "index '${idx.name}' on '${schema.entityName}'")
                if (prev != null) {
                    errors.add(
                        "Index name '${idx.name}' on schema '${schema.entityName}' collides with " +
                            "$prev — relation names must be globally unique",
                    )
                }
            }
            // The Postgres driver creates idx_<table>_<col>_unique for every unique column that is
            // not the primary key.
            for (col in columns) {
                if (!col.unique || col.primaryKey) continue
                val synth = "idx_${table}_${col.name}_unique"
                val prev = relationOwners.put(synth, "synthesized unique index '$synth' on '${schema.entityName}'")
                if (prev != null) {
                    errors.add(
                        "Synthesized unique index '$synth' for column '${col.name}' on " +
                            "schema '${schema.entityName}' collides with $prev — " +
                            "relation names must be globally unique",
                    )
                }
            }
        }
        return errors
    }

    /**
     * Identifies one many-to-many relationship: the junction and its two junction edges in
     * sorted order, so a declaration from either side gets the same key.
     */
    private fun m2mCanonicalKey(junctionName: String, sourceEdge: String, targetEdge: String): Triple<String, String, String> {
        val (lo, hi) = if (sourceEdge <= targetEdge) sourceEdge to targetEdge else targetEdge to sourceEdge
        return Triple(junctionName, lo, hi)
    }

    /**
     * Two many-to-many declarations may share a junction and edge pair only as the two sides of
     * one relationship: both `throughLink` or both `throughEntity`, with the source and target
     * edges swapped.
     */
    private fun findManyToManyOrientationErrors(schemas: List<EntSchema>): List<String> {
        data class M2MDecl(
            val declaringSchema: String,
            val edgeName: String,
            val edgeApiName: String,
            val junctionName: String,
            val sourceEdge: String,
            val targetEdge: String,
            val mode: String, // "throughLink" or "throughEntity"
        )

        fun canonicalKey(d: M2MDecl): Triple<String, String, String> =
            m2mCanonicalKey(d.junctionName, d.sourceEdge, d.targetEdge)

        val declarations = mutableListOf<M2MDecl>()
        for (schema in schemas) {
            for (edge in schema.edges()) {
                val m2m = edge.kind as? EdgeKind.ManyToMany ?: continue
                val through = m2m.through
                val junctionName = through.junction.entityName
                val mode = when (through) {
                    is ManyToManyThrough.LinkTable -> "throughLink"
                    is ManyToManyThrough.ThroughEntity -> "throughEntity"
                }
                declarations += M2MDecl(
                    declaringSchema = schema.entityName,
                    edgeName = edge.name,
                    edgeApiName = edge.apiName,
                    junctionName = junctionName,
                    sourceEdge = through.sourceEdge,
                    targetEdge = through.targetEdge,
                    mode = mode,
                )
            }
        }

        val errors = mutableListOf<String>()
        val byCanonical = declarations.groupBy { canonicalKey(it) }
        for ((_, group) in byCanonical) {
            if (group.size < 2) continue

            val modes = group.map { it.mode }.toSet()
            if (modes.size > 1) {
                val descriptions = group.joinToString(", ") {
                    "${it.mode} on '${it.declaringSchema}.${it.edgeApiName}' " +
                        "(storage '${it.edgeName}'; junction edges ${it.sourceEdge}, ${it.targetEdge})"
                }
                errors.add(
                    "Mixed M2M write models for the same canonical relationship over junction " +
                        "'${group[0].junctionName}' with edge pair {${group[0].sourceEdge}, ${group[0].targetEdge}}: " +
                        "$descriptions. The same junction edge pair must be modelled consistently — " +
                        "both sides as throughLink (pair-swapped) or both as throughEntity, not one of each.",
                )
                continue
            }

            // Three or more declarations always repeat an orientation, so this rejects them too.
            val byOrientation = group.groupBy { it.sourceEdge to it.targetEdge }
            for ((orientation, sameOrientation) in byOrientation) {
                if (sameOrientation.size < 2) continue
                val descriptions = sameOrientation.joinToString(", ") {
                    "'${it.declaringSchema}.${it.edgeApiName}' (storage '${it.edgeName}')"
                }
                errors.add(
                    "Same-orientation alias M2M declarations on junction '${group[0].junctionName}' " +
                        "with orientation key (${orientation.first}, ${orientation.second}): $descriptions. " +
                        "Two declarations over one junction must be pair-swapped (the two endpoints, " +
                        "one (source, target) and the other (target, source)); multiple declarations " +
                        "sharing the same (sourceEdge, targetEdge) alias the same relationship and " +
                        "direction and aren't supported.",
                )
            }
        }
        return errors
    }

    /**
     * `throughLink` helpers write junction rows straight through the driver, without the
     * junction's repo. Each rule below rejects a junction that those writes would get wrong.
     */
    private fun findThroughLinkJunctionErrors(schemas: List<EntSchema>): List<String> {
        val errors = mutableListOf<String>()
        // The relationships declared from both sides, which Rule 6b applies to.
        val twoSidedKeys: Set<Triple<String, String, String>> = run {
            val counts = mutableMapOf<Triple<String, String, String>, Int>()
            for (schema in schemas) {
                for (edge in schema.edges()) {
                    val m2m = edge.kind as? EdgeKind.ManyToMany ?: continue
                    val through = m2m.through as? ManyToManyThrough.LinkTable ?: continue
                    val jn = through.junction.entityName
                    val k = m2mCanonicalKey(jn, through.sourceEdge, through.targetEdge)
                    counts[k] = (counts[k] ?: 0) + 1
                }
            }
            counts.filterValues { it == 2 }.keys
        }

        for (schema in schemas) {
            for (edge in schema.edges()) {
                val m2m = edge.kind as? EdgeKind.ManyToMany ?: continue
                val through = m2m.through as? ManyToManyThrough.LinkTable ?: continue

                val junction = through.junction
                val junctionName = junction.entityName
                val ctx = "throughLink edge '${schema.entityName}.${edge.apiName}' " +
                    "(storage '${edge.name}', junction '$junctionName')"

                val junctionEdges = junction.edges()
                val sourceJunctionEdge = junctionEdges.firstOrNull { it.name == through.sourceEdge }
                if (sourceJunctionEdge == null) {
                    errors.add("$ctx: sourceEdge '${through.sourceEdge}' not found on junction (codegen invariant)")
                    continue
                }
                val targetJunctionEdge = junctionEdges.firstOrNull { it.name == through.targetEdge }
                if (targetJunctionEdge == null) {
                    errors.add("$ctx: targetEdge '${through.targetEdge}' not found on junction (codegen invariant)")
                    continue
                }
                val sourceBt = sourceJunctionEdge.kind as EdgeKind.BelongsTo
                val targetBt = targetJunctionEdge.kind as EdgeKind.BelongsTo

                // Rule 2: non-null junction FKs.
                if (!sourceBt.required) {
                    errors.add(
                        "$ctx: source junction edge '${sourceJunctionEdge.apiName}' (storage '${sourceJunctionEdge.name}') is nullable; " +
                            "throughLink requires both junction belongsTo edges to be non-null. " +
                            "Drop `.nullable()` on the junction, or model this relationship as throughEntity.",
                    )
                }
                if (!targetBt.required) {
                    errors.add(
                        "$ctx: target junction edge '${targetJunctionEdge.apiName}' (storage '${targetJunctionEdge.name}') is nullable; " +
                            "throughLink requires both junction belongsTo edges to be non-null. " +
                            "Drop `.nullable()` on the junction, or model this relationship as throughEntity.",
                    )
                }

                // Rule 4: OnDelete.CASCADE explicit.
                if (sourceBt.onDelete != OnDelete.CASCADE) {
                    errors.add(
                        "$ctx: source junction edge '${sourceJunctionEdge.apiName}' (storage '${sourceJunctionEdge.name}') has onDelete=" +
                            "${sourceBt.onDelete}; throughLink requires explicit OnDelete.CASCADE on " +
                            "both junction belongsTo edges. Add `.onDelete(OnDelete.CASCADE)` or " +
                            "model this relationship as throughEntity.",
                    )
                }
                if (targetBt.onDelete != OnDelete.CASCADE) {
                    errors.add(
                        "$ctx: target junction edge '${targetJunctionEdge.apiName}' (storage '${targetJunctionEdge.name}') has onDelete=" +
                            "${targetBt.onDelete}; throughLink requires explicit OnDelete.CASCADE on " +
                            "both junction belongsTo edges. Add `.onDelete(OnDelete.CASCADE)` or " +
                            "model this relationship as throughEntity.",
                    )
                }

                // Rule 4a: no `.uniqueIndex()` on a junction edge.
                if (sourceBt.unique) {
                    errors.add(
                        "$ctx: source junction edge '${sourceJunctionEdge.apiName}' (storage '${sourceJunctionEdge.name}') declares `.uniqueIndex()`; this " +
                            "constrains each ${sourceJunctionEdge.target.entityName} " +
                            "to at most one junction row, turning the relationship into 1:1 and breaking " +
                            "M2M helper semantics. Drop `.uniqueIndex()` (the composite unique pair " +
                            "index from Rule 6 already enforces pair uniqueness) or model this " +
                            "relationship as throughEntity / hasOne+belongsTo.",
                    )
                }
                if (targetBt.unique) {
                    errors.add(
                        "$ctx: target junction edge '${targetJunctionEdge.apiName}' (storage '${targetJunctionEdge.name}') declares `.uniqueIndex()`; this " +
                            "constrains each ${targetJunctionEdge.target.entityName} " +
                            "to at most one junction row, turning the relationship into 1:1 and breaking " +
                            "M2M helper semantics. Drop `.uniqueIndex()` (the composite unique pair " +
                            "index from Rule 6 already enforces pair uniqueness) or model this " +
                            "relationship as throughEntity / hasOne+belongsTo.",
                    )
                }

                val sourceFkCol = sourceBt.column
                val targetFkCol = targetBt.column

                // Rule 1a: no belongsTo edge besides the two named ones. Rule 1b cannot catch one,
                // because scalarFields() leaves out every belongsTo column.
                val extraBelongsTo = junctionEdges
                    .filter { it.kind is EdgeKind.BelongsTo }
                    .filter { it !== sourceJunctionEdge && it !== targetJunctionEdge }
                if (extraBelongsTo.isNotEmpty()) {
                    val names = extraBelongsTo.joinToString(", ") {
                        val bt = it.kind as EdgeKind.BelongsTo
                        val col = bt.column
                        "'${it.apiName}' (storage '${it.name}', FK column '$col' → ${it.target.entityName})"
                    }
                    errors.add(
                        "$ctx: junction declares extra belongsTo edge(s) beyond the named " +
                            "sourceEdge/targetEdge: $names. throughLink helpers only populate the two " +
                            "FK columns named in the manyToMany declaration, so any additional " +
                            "junction FK would be left unset on insert. Drop the extra edge(s) or " +
                            "model this relationship as throughEntity.",
                    )
                }

                // Rule 1b: no payload fields.
                val payload = scalarFields(junction)
                if (payload.isNotEmpty()) {
                    val names = payload.joinToString(", ") { "'${it.apiName}' (column '${it.name}')" }
                    errors.add(
                        "$ctx: junction carries payload field(s) $names besides the id and the two " +
                            "FK columns; throughLink helpers bypass the junction repo, so payload " +
                            "fields would silently skip defaults/hooks/validation. Move these fields " +
                            "to a domain-entity junction declared with throughEntity, or drop them.",
                    )
                }

                // Rule 3: no write-time modifiers on FK edges or their backing fields.
                val fieldsByName = junction.fields().associateBy { it.name }
                for ((label, junctionEdge) in listOf("source" to sourceJunctionEdge, "target" to targetJunctionEdge)) {
                    val belongsTo = junctionEdge.kind as EdgeKind.BelongsTo
                    if (belongsTo.immutable) {
                        errors.add(
                            "$ctx: $label FK edge '${junctionEdge.apiName}' (storage '${junctionEdge.name}') is `.immutable()`; " +
                                "throughLink helpers never update junction rows, so the marker adds " +
                                "no enforcement on this path. Drop it or use throughEntity.",
                        )
                    }
                    val fkCol = belongsTo.column
                    val backing = fieldsByName[fkCol] ?: continue // synthesized FK has no backing Field, nothing to check
                    if (backing.sensitive) {
                        errors.add(
                            "$ctx: $label FK backing field '${backing.apiName}' (column '${backing.name}') is `.sensitive()`; " +
                                "throughLink helpers bypass junction toString redaction, so the " +
                                "modifier would silently not apply. Drop it or use throughEntity.",
                        )
                    }
                    if (backing.default != null) {
                        errors.add(
                            "$ctx: $label FK backing field '${backing.apiName}' (column '${backing.name}') has a `.default(...)`; " +
                                "throughLink helpers insert junction rows directly through the driver " +
                                "and never apply field defaults. Drop the default or use throughEntity.",
                        )
                    }
                    if (backing.updateDefault != null) {
                        errors.add(
                            "$ctx: $label FK backing field '${backing.apiName}' (column '${backing.name}') has an " +
                                "`.updateDefault(...)`; throughLink helpers do not update junction " +
                                "rows after insert, so the marker is inert. Drop it or use throughEntity.",
                        )
                    }
                    if (backing.immutable) {
                        errors.add(
                            "$ctx: $label FK backing field '${backing.apiName}' (column '${backing.name}') is `.immutable()`; " +
                                "throughLink helpers never update junction rows, so the marker adds " +
                                "no enforcement on this path. Drop it or use throughEntity.",
                        )
                    }
                    // No check for a unique backing field: finalization requires its edge to be
                    // unique too, and Rule 4a has already rejected that.
                }

                // Rule 5: id strategy not EXPLICIT.
                if (idStrategyName(junction) == "EXPLICIT") {
                    errors.add(
                        "$ctx: junction id strategy is EXPLICIT (caller-provided id); throughLink " +
                            "helpers cannot mint caller ids. Use an auto-numeric id (EntId.long() / " +
                            "EntId.int()) or a client-UUID id (EntId.uuid()), or model this " +
                            "relationship as throughEntity.",
                    )
                }

                // Rule 6: a non-partial unique index on the two FK columns, in either order.
                val indexes = try {
                    junction.indexes()
                } catch (e: Exception) {
                    // The remaining rules are all about the junction's indexes.
                    errors.add("$ctx: junction indexes could not be resolved: ${e.message}")
                    continue
                }
                val qualifying = indexes.firstOrNull {
                    it.unique &&
                        it.where == null &&
                        it.fields.size == 2 &&
                        it.fields.toSet() == setOf(sourceFkCol, targetFkCol)
                }
                if (qualifying == null) {
                    errors.add(
                        "$ctx: junction is missing a non-partial unique composite index on the " +
                            "pair ($sourceFkCol, $targetFkCol) (either column order). Declare one with " +
                            "`index(\"<name>\", <source_fk>, <target_fk>).unique()` (no `.where(...)`), " +
                            "or model this relationship as throughEntity.",
                    )
                }

                // Rule 6b: each side of a two-sided relationship reads by its own source FK, so it
                // needs an index that leads with it; the unique pair index covers only one side.
                // A lone declaration is exempt, so its source reads can be sequential scans when
                // its pair index leads with the target FK.
                val isTwoSided = m2mCanonicalKey(junctionName, through.sourceEdge, through.targetEdge) in twoSidedKeys
                if (isTwoSided) {
                    val hasLeading = indexes.any { it.where == null && it.fields.firstOrNull() == sourceFkCol }
                    if (!hasLeading) {
                        errors.add(
                            "$ctx is one side of a two-sided link table, so it reads by its source FK " +
                                "'$sourceFkCol', but the junction has no non-partial index leading with " +
                                "'$sourceFkCol'. Declare one leading with the source FK, e.g. " +
                                "`index(\"<name>\", <$sourceFkCol field>, <$targetFkCol field>)` " +
                                "(unique or not). The unique pair index only covers the side it leads with.",
                        )
                    }
                }

                // Rule 6a: no unique index on one FK column alone.
                val badFkUniqueIndex = indexes.firstOrNull { idx ->
                    idx.unique && idx.fields.size == 1 &&
                        (idx.fields.single() == sourceFkCol || idx.fields.single() == targetFkCol)
                }
                if (badFkUniqueIndex != null) {
                    errors.add(
                        "$ctx: junction declares unique single-column index '${badFkUniqueIndex.name}' " +
                            "on '${badFkUniqueIndex.fields.single()}'; this constrains each endpoint " +
                            "to at most one junction row, turning the M2M into 1:1 and breaking helper " +
                            "semantics. Drop the `.unique()` (a non-unique single-column index for " +
                            "join planning is fine) or model this relationship as throughEntity.",
                    )
                }
            }
        }
        return errors
    }
}
