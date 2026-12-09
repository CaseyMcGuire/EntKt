package entkt.codegen

import entkt.codegen.manifest.formatMemberCollisionDiagnostic
import entkt.codegen.manifest.runMemberCollisionCheck
import entkt.codegen.metadata.columnMetadataFor
import entkt.codegen.metadata.idStrategyName
import entkt.codegen.metadata.resolveEdgeJoin
import entkt.codegen.metadata.resolveM2MEdgeJoin
import entkt.codegen.metadata.scalarFields
import entkt.codegen.query.indexHelperTree
import entkt.runtime.driver.findConstraintNameClashes
import entkt.schema.EdgeKind
import entkt.schema.EntSchema
import entkt.schema.ManyToManyThrough
import entkt.schema.OnDelete

/** The checks that decide whether a set of schemas is valid for code generation and migrations. */
object SchemaValidator {

    /**
     * Validate the schema graph: finalization, cross-schema constraints,
     * member-name collisions, and relation-name uniqueness. Returns a
     * [ValidationResult] rather than throwing.
     */
    fun validate(schemas: List<EntSchema>): ValidationResult {
        val errors = mutableListOf<String>()

        // Finalization can leave schemas in a partially-resolved state on
        // failure, so if it fails we report the error and stop early.
        try {
            ensureFinalized(schemas)
        } catch (e: Exception) {
            return ValidationResult(valid = false, errors = listOf(e.message ?: e.toString()))
        }

        // Run column/edge/index resolution per schema, collecting all
        // errors rather than stopping at the first one.
        val schemaToEntityName = schemas.associate { it to it.entityName }
        for (schema in schemas) {
            validateSchema(schema, schemaToEntityName, errors)
        }

        // generated-member collision checks: generated-member-name collision detection. Runs
        // AFTER per-schema column/edge/index resolution so that
        // FK metadata is available to the manifest builder.
        // Shared with [EntGenerator.generate] via
        // [runMemberCollisionCheck] so direct codegen callers
        // that bypass this validator still get the check.
        for (collision in runMemberCollisionCheck(schemas, schemaToEntityName)) {
            errors.add(formatMemberCollisionDiagnostic(collision))
        }

        // Cross-schema client-property checks, shared with
        // [EntGenerator.generate] so this validator cannot call a schema
        // valid that generation rejects.
        errors.addAll(findClientNameErrors(schemas))

        // Schema names that would shadow Kotlin default imports inside
        // the generated package — shared with [EntGenerator.generate]
        // under the same contract.
        errors.addAll(findShadowedKotlinTypeNameErrors(schemas))

        return if (errors.isEmpty()) {
            ValidationResult(valid = true, errors = emptyList())
        } else {
            ValidationResult(valid = false, errors = errors)
        }
    }

    /** PostgreSQL NAMEDATALEN - 1: identifiers beyond this are silently truncated. */
    private const val MAX_IDENTIFIER_BYTES = 63

    private fun checkIdentifierLength(
        kind: String,
        entityName: String,
        identifier: String,
        errors: MutableList<String>,
    ) {
        val bytes = identifier.toByteArray(Charsets.UTF_8).size
        if (bytes > MAX_IDENTIFIER_BYTES) {
            errors.add(
                "$entityName: $kind name '$identifier' is $bytes bytes, but PostgreSQL silently " +
                    "truncates identifiers longer than $MAX_IDENTIFIER_BYTES bytes (quoted or not). " +
                    "The truncated name would permanently desynchronize the migration differ from " +
                    "the database — shorten the name.",
            )
        }
    }

    private fun validateSchema(
        schema: EntSchema,
        schemaToEntityName: Map<EntSchema, String>,
        errors: MutableList<String>,
    ) {
        val errorCountBeforeThisSchema = errors.size
        val columns = columnMetadataFor(schema, schemaToEntityName)

        // PostgreSQL silently truncates identifiers longer than 63
        // bytes (NAMEDATALEN - 1) — quoting does not exempt them. A
        // too-long table or column name would ship, get truncated
        // server-side, and then never introspect back under its
        // declared name: the migration differ re-emits the same create
        // on every run (and for columns also proposes dropping the
        // real, truncated one). Index and FK-constraint names are
        // hash-truncated by the renderers' normalizeIdentifier and are
        // safe; table and column names have no such normalization, so
        // reject them up front.
        checkIdentifierLength("table", schema.entityName, schema.tableName, errors)
        for (col in columns) {
            checkIdentifierLength("column", schema.entityName, col.name, errors)
        }

        // Report every edge whose join cannot be resolved.
        for (edge in schema.edges()) {
            try {
                if (edge.kind is EdgeKind.ManyToMany) {
                    resolveM2MEdgeJoin(edge, schema, schemaToEntityName)
                } else {
                    resolveEdgeJoin(edge, schema)
                }
            } catch (e: Exception) {
                errors.add(e.message ?: e.toString())
            }
        }

        // Index-helper generation collisions (two columns resolving to the
        // same helper name at one stage, or two index prefixes resolving to
        // the same generated stage-class name) fail codegen. Build the helper
        // tree here too so validate() / explain() report the same problem
        // instead of advertising (via ExplainedIndex.helpers) a helper
        // surface codegen would reject. Shared with codegen through
        // [indexHelperTree].
        try {
            indexHelperTree(schema, schemaToEntityName)
        } catch (e: Exception) {
            errors.add(e.message ?: e.toString())
        }

        // Constraint names are checked on the entity schema the migration path builds, and only
        // for a schema that is otherwise valid, so an earlier error is not reported twice.
        if (errors.size == errorCountBeforeThisSchema) {
            try {
                val entitySchema = buildEntitySchema(schema.entityName, schema, schemaToEntityName)
                for (clash in entitySchema.findConstraintNameClashes(::normalizeIdentifier)) {
                    errors.add("${schema.entityName}: $clash")
                }
            } catch (e: Exception) {
                errors.add(e.message ?: e.toString())
            }
        }
    }

    /** The cross-schema checks that read finalized schemas. Throws at the first problem. */
    internal fun validateSchemaGraphOrThrow(schemas: List<EntSchema>) {
        validateEdgeTargetIdentity(schemas)
        validateUniqueNamesAndTables(schemas)
        val schemaToEntityName = schemas.associate { it to it.entityName }
        // Generated-member-name collision detection (generated-member collision checks) is run by
        // [EntGenerator.generate] after this finalization step via
        // [runMemberCollisionCheck], producing per-artifact diagnostics.
        // The older single-namespace `validateMemberNames` was removed
        // because the manifest-based check is a strict superset on the
        // cases it covered and reports the schema, artifact, and source
        // for each collision rather than a single "both generate
        // property" message.
        validateRelationNames(schemas, schemaToEntityName)
        validateM2MOrientation(schemas, schemaToEntityName)
        validateThroughLinkJunctions(schemas, schemaToEntityName)
    }

    /**
     * Members the generated clients always declare, public and private
     * alike. A schema whose `clientName` matches one of these would emit a
     * second declaration of that name on `EntClient`, so the name is
     * reserved.
     *
     * Hand-maintained mirror of `ClientGenerator`, like the fixed-member
     * lists in the generated-member manifest.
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
     * Every problem with a schema's declared `clientName`, as one diagnostic
     * per problem.
     *
     * These are cross-schema and cross-artifact checks, so they cannot live
     * in the per-schema generated-member manifest. Both codegen entry points
     * run them — [EntGenerator.generate] by throwing, [SchemaInspector.validate]
     * by collecting — so validation never reports a schema as valid that
     * generation would reject.
     */
    internal fun findClientNameErrors(schemas: List<EntSchema>): List<String> = buildList {
        // `clientName` is emitted verbatim as a property on the generated
        // clients, so it can collide with a fixed member there.
        for (schema in schemas.filter { it.clientName in FIXED_CLIENT_MEMBERS }) {
            add(
                "schema '${schema.entityName}' declares clientName = '${schema.clientName}', which collides " +
                    "with a fixed member of the generated client. Choose another clientName.",
            )
        }

        // Two schemas declaring the same one would emit conflicting
        // declarations on every client artifact. Distinct schema class names
        // do not help: the client property is explicit and independent of
        // the class.
        for ((prop, group) in schemas.groupBy { it.clientName }.filterValues { it.size > 1 }) {
            add(
                "schemas ${group.joinToString(", ") { "'${it.entityName}'" }} all declare " +
                    "clientName = '$prop'",
            )
        }
    }

    /**
     * Kotlin declarations that generated sources may reference as bare,
     * unimported names. All generated files share one package with the
     * entity classes they describe, and a same-package declaration
     * outranks Kotlin's DEFAULT imports (explicit imports outrank both),
     * so the breaking class is precisely a name an emitter writes as raw
     * text: it carries no import, resolves to the same-package entity, and
     * the output does not compile — in files that may never otherwise
     * mention the entity. Names emitted through KotlinPoet `%T`
     * references are safe (they get an explicit import, which wins), but
     * raw emissions have recurred across emitters — `Regex` in the
     * `match()` validator was found after the eager sites — and any
     * missed one ships uncompilable source with no diagnostic. So the set
     * is deliberately conservative: every name generated code references
     * bare today, plus the primitive/stdlib family as margin for future
     * emitters. Over-rejecting a name like `Int` costs a rename prompted
     * by a clear message; under-rejecting costs a wall of compiler errors
     * in generated code.
     *
     * The application's viewer type is rejected for the same names, by
     * [parseViewerType]. Every generated file that names the viewer imports
     * it explicitly, and an explicit import outranks the default imports
     * too.
     */
    internal val SHADOWABLE_KOTLIN_NAMES = setOf(
        "Any", "Boolean", "Byte", "ByteArray", "Char", "Comparable", "Double",
        "Exception", "Float", "IllegalArgumentException", "IllegalStateException",
        "Int", "JvmOverloads", "List", "Long", "Map", "MutableList", "MutableMap",
        "MutableSet", "Nothing", "OptIn", "Pair", "Regex", "RegexOption", "Set",
        "Short", "String", "Suppress", "Throwable", "Unit",
    )

    /**
     * Cross-schema check shared by [EntGenerator.generate] (throwing) and
     * [SchemaInspector.validate] (collecting): entity schema names that
     * shadow the Kotlin declarations in [SHADOWABLE_KOTLIN_NAMES] are
     * rejected — see that property's KDoc for why generation cannot make
     * such names work.
     */
    internal fun findShadowedKotlinTypeNameErrors(schemas: List<EntSchema>): List<String> = buildList {
        for (schema in schemas.filter { it.entityName in SHADOWABLE_KOTLIN_NAMES }) {
            add(
                "schema '${schema.entityName}' is named after the Kotlin declaration '${schema.entityName}', which " +
                    "generated sources in the same package reference through default imports; the " +
                    "entity class would shadow it and make the generated code uncompilable. Rename " +
                    "the schema class.",
            )
        }
    }

    /**
     * Verify that all edge targets and M2M junction targets are instances
     * in the current schema set. Pre-finalized schemas may have been
     * resolved against a different registry whose instances are not the
     * same objects, causing identity-based lookups to silently miss.
     */
    private fun validateEdgeTargetIdentity(schemas: List<EntSchema>) {
        val instanceSet = schemas.toSet()
        for (schema in schemas) {
            for (edge in schema.edges()) {
                if (edge.target !in instanceSet) {
                    error(
                        "Edge '${edge.apiName}' (storage '${edge.name}') on schema '${schema.entityName}' " +
                            "resolved to a target " +
                            "instance not in the current schema set — this typically means a " +
                            "pre-finalized schema was mixed with freshly-constructed peers. " +
                            "Pass all schemas unfinalized and let ensureFinalized() resolve them together.",
                    )
                }
                val m2m = edge.kind as? EdgeKind.ManyToMany
                if (m2m != null && m2m.through.junction !in instanceSet) {
                    error(
                        "Edge '${edge.apiName}' (storage '${edge.name}') on schema '${schema.entityName}' " +
                            "has a ManyToMany junction " +
                            "schema instance (table '${m2m.through.junction.tableName}') not in the " +
                            "current schema set — this typically means a pre-finalized schema was " +
                            "mixed with a freshly-constructed junction. Pass all schemas unfinalized " +
                            "and let ensureFinalized() resolve them together.",
                    )
                }
            }
        }
    }

    /** Reject duplicate schema class names and duplicate table names. */
    private fun validateUniqueNamesAndTables(schemas: List<EntSchema>) {
        val byName = schemas.groupBy { it.entityName }
        for ((name, group) in byName) {
            if (group.size > 1) {
                val tables = group.joinToString(", ") { it.tableName }
                error("Multiple schemas share the name '$name' (tables: $tables) — schema class names must be unique")
            }
        }
        val byTable = schemas.groupBy { it.tableName }
        for ((table, group) in byTable) {
            if (group.size > 1) {
                val names = group.joinToString(", ") { it.entityName }
                error("Multiple schemas map to table '$table': $names")
            }
        }
    }

    /**
     * PostgreSQL relation names (tables, indexes, sequences) share a
     * namespace. Collect every name that will become a Postgres relation
     * and reject collisions: table names, explicit index names, and
     * synthesized unique-column index names (idx_<table>_<col>_unique).
     */
    private fun validateRelationNames(
        schemas: List<EntSchema>,
        schemaToEntityName: Map<EntSchema, String>,
    ) {
        val relationOwners = mutableMapOf<String, String>()
        for (schema in schemas) {
            relationOwners[schema.tableName] = "table '${schema.entityName}'"
        }
        for (schema in schemas) {
            val table = schema.tableName
            // Explicit index names from index("name", ...)
            for (idx in schema.indexes()) {
                val prev = relationOwners.put(idx.name, "index '${idx.name}' on '${schema.entityName}'")
                if (prev != null) {
                    error(
                        "Index name '${idx.name}' on schema '${schema.entityName}' collides with " +
                            "$prev — relation names must be globally unique",
                    )
                }
            }
            // Synthesized unique-column index names. The Postgres driver
            // emits CREATE UNIQUE INDEX idx_<table>_<col>_unique for every
            // non-PK unique column — including fields that gain uniqueness
            // from a .uniqueIndex() edge via .field(handle).
            val columns = columnMetadataFor(schema, schemaToEntityName)
            for (col in columns) {
                if (!col.unique || col.primaryKey) continue
                val synth = "idx_${table}_${col.name}_unique"
                val prev = relationOwners.put(synth, "synthesized unique index '$synth' on '${schema.entityName}'")
                if (prev != null) {
                    error(
                        "Synthesized unique index '$synth' for column '${col.name}' on " +
                            "schema '${schema.entityName}' collides with $prev — " +
                            "relation names must be globally unique",
                    )
                }
            }
        }
    }

    /**
     * Canonical relationship identity for an M2M declaration: the junction
     * schema name plus the *unordered* junction-edge pair (sorted), so both
     * orientations of the same link table map to the same key. Shared by
     * [validateM2MOrientation] and [validateThroughLinkJunctions] so they agree
     * on what counts as "the same relationship" / a two-sided declaration.
     */
    private fun m2mCanonicalKey(junctionName: String, sourceEdge: String, targetEdge: String): Triple<String, String, String> {
        val (lo, hi) = if (sourceEdge <= targetEdge) sourceEdge to targetEdge else targetEdge to sourceEdge
        return Triple(junctionName, lo, hi)
    }

    /**
     * Reject incompatible M2M declarations that share a canonical relationship
     * identity (same junction class plus the same unordered pair of junction
     * `belongsTo` edges), for both `throughLink` and `throughEntity`.
     *
     * Per relationship identity:
     * - **One** declaration: always allowed (the lone-side case).
     * - **Two** declarations: allowed **only if pair-swapped** — one's
     *   `(sourceEdge, targetEdge)` is the other's `(targetEdge, sourceEdge)`.
     *   This is how both orientations of a symmetric link table are declared.
     *   Two declarations with the **same** orientation are rejected as
     *   a same-orientation alias.
     * - **Three or more** declarations: rejected (only two distinct orientations
     *   exist over a 2-edge junction, so 3+ necessarily repeats one).
     * - **Mixed** `throughLink` + `throughEntity` over one identity: rejected —
     *   the same junction edge pair must be modelled consistently.
     *
     * `ManyToManyBuilder.resolve()` already enforces that `sourceEdge` points back
     * at the declaring schema and `targetEdge` at the M2M target type parameter, so
     * a same-orientation alias across two distinct declaring schemas is unreachable
     * (the junction `belongsTo` cannot target both schemas) — same-orientation
     * aliases only need detecting within a single declaring schema.
     */
    private fun validateM2MOrientation(
        schemas: List<EntSchema>,
        schemaToEntityName: Map<EntSchema, String>,
    ) {
        data class M2MDecl(
            val declaringSchema: String,
            /** Storage edge name — part of the canonical relationship key. */
            val edgeName: String,
            /** Kotlin declaration name, for the diagnostics below. */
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
                val junctionName = schemaToEntityName[through.junction]
                    ?: error(
                        "M2M edge '${edge.apiName}' (storage '${edge.name}') on schema '${schema.entityName}' references junction " +
                            "${through.junction.tableName} which is not in the current schema set",
                    )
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

        val byCanonical = declarations.groupBy { canonicalKey(it) }
        for ((_, group) in byCanonical) {
            if (group.size < 2) continue

            val modes = group.map { it.mode }.toSet()
            if (modes.size > 1) {
                val descriptions = group.joinToString(", ") {
                    "${it.mode} on '${it.declaringSchema}.${it.edgeApiName}' " +
                        "(storage '${it.edgeName}'; junction edges ${it.sourceEdge}, ${it.targetEdge})"
                }
                error(
                    "Mixed M2M write models for the same canonical relationship over junction " +
                        "'${group[0].junctionName}' with edge pair {${group[0].sourceEdge}, ${group[0].targetEdge}}: " +
                        "$descriptions. The same junction edge pair must be modelled consistently — " +
                        "both sides as throughLink (pair-swapped) or both as throughEntity, not one of each.",
                )
            }

            // Same-mode group (throughLink or throughEntity): two declarations
            // are allowed only when they are pair-swapped — one (source, target),
            // the other (target, source) — the two endpoints of one relationship.
            // Same-orientation declarations are alias traversal names over the
            // same relationship and direction; reject them. (Three or more over a
            // two-element edge pair always force a same-orientation collision by
            // pigeonhole, so this also covers the ≥3 case.) symmetric link-table writes makes
            // throughLink consistent with the throughEntity bidirectional shape.
            val byOrientation = group.groupBy { it.sourceEdge to it.targetEdge }
            for ((orientation, sameOrientation) in byOrientation) {
                if (sameOrientation.size < 2) continue
                val descriptions = sameOrientation.joinToString(", ") {
                    "'${it.declaringSchema}.${it.edgeApiName}' (storage '${it.edgeName}')"
                }
                error(
                    "Same-orientation alias M2M declarations on junction '${group[0].junctionName}' " +
                        "with orientation key (${orientation.first}, ${orientation.second}): $descriptions. " +
                        "Two declarations over one junction must be pair-swapped (the two endpoints, " +
                        "one (source, target) and the other (target, source)); multiple declarations " +
                        "sharing the same (sourceEdge, targetEdge) alias the same relationship and " +
                        "direction and aren't supported.",
                )
            }
        }
    }

    /**
     * Verify that every `throughLink(...)` M2M edge points at a junction
     * schema satisfying the direct-helper safety constraints from M2M schema modeling
     * (junction-shape rules). Schemas that fail any rule are rejected with
     * a message naming the failing junction and the rule that didn't hold;
     * the caller's options are to fix the junction shape or switch the
     * edge to `throughEntity(...)`.
     *
     * Rules enforced here:
     * 1. Junction has exactly `id` + the two FK columns (no payload fields).
     * 2. Both junction `belongsTo` edges are non-null.
     * 3. The FK backing fields carry no write-time modifiers (sensitive,
     *    default, updateDefault, immutable).
     * 4. Both junction `belongsTo` edges declare `OnDelete.CASCADE`
     *    explicitly.
     * 5. Junction id strategy is not `EXPLICIT` (auto-numeric or
     *    client-UUID only).
     * 6. Junction declares a non-partial unique index on the unordered FK
     *    pair `{sourceFkColumn, targetFkColumn}` (either column order).
     * 6b. For a relationship declared from both endpoints, each side
     *    additionally needs a non-partial index leading with its own source FK.
     */
    private fun validateThroughLinkJunctions(
        schemas: List<EntSchema>,
        schemaToEntityName: Map<EntSchema, String>,
    ) {
        // Canonical relationship identities (junction + unordered edge pair)
        // declared from BOTH endpoints. Each side
        // of such a declaration reads by its OWN source FK, so each needs a
        // source-FK-leading index (Rule 6b). A lone declaration is exempt.
        val twoSidedKeys: Set<Triple<String, String, String>> = run {
            val counts = mutableMapOf<Triple<String, String, String>, Int>()
            for (schema in schemas) {
                for (edge in schema.edges()) {
                    val m2m = edge.kind as? EdgeKind.ManyToMany ?: continue
                    val through = m2m.through as? ManyToManyThrough.LinkTable ?: continue
                    val jn = schemaToEntityName[through.junction] ?: continue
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
                val junctionName = schemaToEntityName[junction]
                    ?: error(
                        "throughLink edge '${schema.entityName}.${edge.apiName}' (storage '${edge.name}') references junction " +
                            "${junction.tableName} which is not in the current schema set",
                    )
                val ctx = "throughLink edge '${schema.entityName}.${edge.apiName}' " +
                    "(storage '${edge.name}', junction '$junctionName')"

                val junctionEdges = junction.edges()
                val sourceJunctionEdge = junctionEdges.firstOrNull { it.name == through.sourceEdge }
                    ?: error("$ctx: sourceEdge '${through.sourceEdge}' not found on junction (codegen invariant)")
                val targetJunctionEdge = junctionEdges.firstOrNull { it.name == through.targetEdge }
                    ?: error("$ctx: targetEdge '${through.targetEdge}' not found on junction (codegen invariant)")
                val sourceBt = sourceJunctionEdge.kind as EdgeKind.BelongsTo
                val targetBt = targetJunctionEdge.kind as EdgeKind.BelongsTo

                // Rule 2: non-null junction FKs.
                if (!sourceBt.required) {
                    error(
                        "$ctx: source junction edge '${sourceJunctionEdge.apiName}' (storage '${sourceJunctionEdge.name}') is nullable; " +
                            "throughLink requires both junction belongsTo edges to be non-null. " +
                            "Drop `.nullable()` on the junction, or model this relationship as throughEntity.",
                    )
                }
                if (!targetBt.required) {
                    error(
                        "$ctx: target junction edge '${targetJunctionEdge.apiName}' (storage '${targetJunctionEdge.name}') is nullable; " +
                            "throughLink requires both junction belongsTo edges to be non-null. " +
                            "Drop `.nullable()` on the junction, or model this relationship as throughEntity.",
                    )
                }

                // Rule 4: OnDelete.CASCADE explicit.
                if (sourceBt.onDelete != OnDelete.CASCADE) {
                    error(
                        "$ctx: source junction edge '${sourceJunctionEdge.apiName}' (storage '${sourceJunctionEdge.name}') has onDelete=" +
                            "${sourceBt.onDelete}; throughLink requires explicit OnDelete.CASCADE on " +
                            "both junction belongsTo edges. Add `.onDelete(OnDelete.CASCADE)` or " +
                            "model this relationship as throughEntity.",
                    )
                }
                if (targetBt.onDelete != OnDelete.CASCADE) {
                    error(
                        "$ctx: target junction edge '${targetJunctionEdge.apiName}' (storage '${targetJunctionEdge.name}') has onDelete=" +
                            "${targetBt.onDelete}; throughLink requires explicit OnDelete.CASCADE on " +
                            "both junction belongsTo edges. Add `.onDelete(OnDelete.CASCADE)` or " +
                            "model this relationship as throughEntity.",
                    )
                }

                // Rule 4a: junction belongsTo edges must not declare `.uniqueIndex()` —
                // that would constrain each source/target endpoint to at most
                // one junction row, turning the M2M into 1:1 and breaking
                // helper semantics like repeated `tags.add(...)` calls.
                if (sourceBt.unique) {
                    error(
                        "$ctx: source junction edge '${sourceJunctionEdge.apiName}' (storage '${sourceJunctionEdge.name}') declares `.uniqueIndex()`; this " +
                            "constrains each ${schemaToEntityName[sourceJunctionEdge.target] ?: sourceJunctionEdge.target.tableName} " +
                            "to at most one junction row, turning the relationship into 1:1 and breaking " +
                            "M2M helper semantics. Drop `.uniqueIndex()` (the composite unique pair " +
                            "index from Rule 6 already enforces pair uniqueness) or model this " +
                            "relationship as throughEntity / hasOne+belongsTo.",
                    )
                }
                if (targetBt.unique) {
                    error(
                        "$ctx: target junction edge '${targetJunctionEdge.apiName}' (storage '${targetJunctionEdge.name}') declares `.uniqueIndex()`; this " +
                            "constrains each ${schemaToEntityName[targetJunctionEdge.target] ?: targetJunctionEdge.target.tableName} " +
                            "to at most one junction row, turning the relationship into 1:1 and breaking " +
                            "M2M helper semantics. Drop `.uniqueIndex()` (the composite unique pair " +
                            "index from Rule 6 already enforces pair uniqueness) or model this " +
                            "relationship as throughEntity / hasOne+belongsTo.",
                    )
                }

                // Resolve FK column names — after `.field(handle)` if explicit,
                // otherwise the column declared directly by belongsTo.
                val sourceFkCol = sourceBt.column
                val targetFkCol = targetBt.column

                // Rule 1a: no extra belongsTo edges beyond the two named in
                // throughLink. An extra junction belongsTo adds an FK column
                // (synthesized or field-backed) the helpers will not populate.
                // `scalarFields()` filters out *all* belongsTo backing columns
                // — including the unnamed extra one — so without this check a
                // third belongsTo would silently slip past Rule 1b's payload
                // scan even though the junction has three FK columns.
                val extraBelongsTo = junctionEdges
                    .filter { it.kind is EdgeKind.BelongsTo }
                    .filter { it !== sourceJunctionEdge && it !== targetJunctionEdge }
                if (extraBelongsTo.isNotEmpty()) {
                    val names = extraBelongsTo.joinToString(", ") {
                        val bt = it.kind as EdgeKind.BelongsTo
                        val col = bt.column
                        "'${it.apiName}' (storage '${it.name}', FK column '$col' → ${schemaToEntityName[it.target] ?: it.target.tableName})"
                    }
                    error(
                        "$ctx: junction declares extra belongsTo edge(s) beyond the named " +
                            "sourceEdge/targetEdge: $names. throughLink helpers only populate the two " +
                            "FK columns named in the manyToMany declaration, so any additional " +
                            "junction FK would be left unset on insert. Drop the extra edge(s) or " +
                            "model this relationship as throughEntity.",
                    )
                }

                // Rule 1b: no payload scalar fields. `scalarFields()` excludes
                // columns that back a belongsTo edge; with Rule 1a above, the
                // only remaining belongsTo-backed columns are the two named
                // FKs, so any leftover scalar here is genuine payload.
                val payload = scalarFields(junction)
                if (payload.isNotEmpty()) {
                    val names = payload.joinToString(", ") { "'${it.apiName}' (column '${it.name}')" }
                    error(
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
                        error(
                            "$ctx: $label FK edge '${junctionEdge.apiName}' (storage '${junctionEdge.name}') is `.immutable()`; " +
                                "throughLink helpers never update junction rows, so the marker adds " +
                                "no enforcement on this path. Drop it or use throughEntity.",
                        )
                    }
                    val fkCol = belongsTo.column
                    val backing = fieldsByName[fkCol] ?: continue // synthesized FK has no backing Field, nothing to check
                    if (backing.sensitive) {
                        error(
                            "$ctx: $label FK backing field '${backing.apiName}' (column '${backing.name}') is `.sensitive()`; " +
                                "throughLink helpers bypass junction toString redaction, so the " +
                                "modifier would silently not apply. Drop it or use throughEntity.",
                        )
                    }
                    if (backing.default != null) {
                        error(
                            "$ctx: $label FK backing field '${backing.apiName}' (column '${backing.name}') has a `.default(...)`; " +
                                "throughLink helpers insert junction rows directly through the driver " +
                                "and never apply field defaults. Drop the default or use throughEntity.",
                        )
                    }
                    if (backing.updateDefault != null) {
                        error(
                            "$ctx: $label FK backing field '${backing.apiName}' (column '${backing.name}') has an " +
                                "`.updateDefault(...)`; throughLink helpers do not update junction " +
                                "rows after insert, so the marker is inert. Drop it or use throughEntity.",
                        )
                    }
                    if (backing.immutable) {
                        error(
                            "$ctx: $label FK backing field '${backing.apiName}' (column '${backing.name}') is `.immutable()`; " +
                                "throughLink helpers never update junction rows, so the marker adds " +
                                "no enforcement on this path. Drop it or use throughEntity.",
                        )
                    }
                    // Note: a `.uniqueIndex()` on the backing field can't survive
                    // schema finalization unless the belongsTo edge also declares
                    // `.uniqueIndex()` (the existing edge/field consistency check
                    // from to-one FK nullability rejects the mismatch). When the edge DOES
                    // declare `.uniqueIndex()`, Rule 4a above fires before we ever look
                    // at the backing field — so a separate Rule 3 unique
                    // check would be dead code.
                }

                // Rule 5: id strategy not EXPLICIT.
                if (idStrategyName(junction) == "EXPLICIT") {
                    error(
                        "$ctx: junction id strategy is EXPLICIT (caller-provided id); throughLink " +
                            "helpers cannot mint caller ids. Use an auto-numeric id (EntId.long() / " +
                            "EntId.int()) or a client-UUID id (EntId.uuid()), or model this " +
                            "relationship as throughEntity.",
                    )
                }

                // Rule 6: a non-partial unique composite index on the unordered
                // FK pair — either column order satisfies it (symmetric link-table writes). Pair
                // uniqueness is order-independent, and a pair-swapped second
                // declaration's "source-first" order is the reverse.
                val indexes = try { junction.indexes() } catch (e: Exception) {
                    error("$ctx: junction indexes could not be resolved: ${e.message}")
                }
                val qualifying = indexes.firstOrNull {
                    it.unique &&
                        it.where == null &&
                        it.fields.size == 2 &&
                        it.fields.toSet() == setOf(sourceFkCol, targetFkCol)
                }
                if (qualifying == null) {
                    error(
                        "$ctx: junction is missing a non-partial unique composite index on the " +
                            "pair ($sourceFkCol, $targetFkCol) (either column order). Declare one with " +
                            "`index(\"<name>\", <source_fk>, <target_fk>).unique()` (no `.where(...)`), " +
                            "or model this relationship as throughEntity.",
                    )
                }

                // Rule 6b (symmetric link-table writes): when the relationship is declared from both
                // endpoints, THIS side does source-keyed reads (set exact-set,
                // add/remove deltas, read traversal, eager-load) by its own
                // source FK — require a non-partial index whose LEADING column is
                // that FK. The unique pair index satisfies only the side it leads
                // with; the opposite endpoint needs its own leading-column index.
                // A LONE declaration is exempt — NOT because it always has a
                // source-leading index (Rule 6 accepts the unique pair index in
                // either column order, so a lone side's only index may lead with
                // the target FK), but for backward compatibility: lone
                // declarations are the pre-existing case, and tightening this
                // would reject schemas the old source-first rule's relaxation now
                // accepts. The cost is a possible sequential-scan source read on
                // such a lone junction — a performance gap, not a correctness
                // issue. See the spec's Backward Compatibility note.
                val isTwoSided = m2mCanonicalKey(junctionName, through.sourceEdge, through.targetEdge) in twoSidedKeys
                if (isTwoSided) {
                    val hasLeading = indexes.any { it.where == null && it.fields.firstOrNull() == sourceFkCol }
                    if (!hasLeading) {
                        error(
                            "$ctx is one side of a two-sided link table, so it reads by its source FK " +
                                "'$sourceFkCol', but the junction has no non-partial index leading with " +
                                "'$sourceFkCol'. Declare one leading with the source FK, e.g. " +
                                "`index(\"<name>\", <$sourceFkCol field>, <$targetFkCol field>)` " +
                                "(unique or not). The unique pair index only covers the side it leads with.",
                        )
                    }
                }

                // Rule 6a: no extra unique index that constrains a single FK
                // column (partial or not). A `unique()` index on just
                // `source_fk` or `target_fk` would force at most one junction
                // row per endpoint — same broken-M2M effect as Rule 4a's
                // `.uniqueIndex()` on the belongsTo edge. The contract explicitly
                // allows additional non-unique single-column indexes (for
                // join planning), so we only reject the unique single-FK
                // case here.
                val badFkUniqueIndex = indexes.firstOrNull { idx ->
                    idx.unique && idx.fields.size == 1 &&
                        (idx.fields.single() == sourceFkCol || idx.fields.single() == targetFkCol)
                }
                if (badFkUniqueIndex != null) {
                    error(
                        "$ctx: junction declares unique single-column index '${badFkUniqueIndex.name}' " +
                            "on '${badFkUniqueIndex.fields.single()}'; this constrains each endpoint " +
                            "to at most one junction row, turning the M2M into 1:1 and breaking helper " +
                            "semantics. Drop the `.unique()` (a non-unique single-column index for " +
                            "join planning is fine) or model this relationship as throughEntity.",
                    )
                }
            }
        }
    }
}
