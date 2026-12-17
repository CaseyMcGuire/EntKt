package entkt.codegen.manifest

import entkt.codegen.apiName
import entkt.codegen.entityName
import entkt.codegen.generatedStem
import entkt.codegen.metadata.EdgeFk
import entkt.codegen.metadata.HelperEligibleM2M
import entkt.codegen.metadata.computeEdgeFks
import entkt.codegen.metadata.scalarFields
import entkt.schema.EdgeKind
import entkt.schema.EntSchema

/**
 * Builds the [GeneratedMemberManifest] of a schema: the members of the entity class, its companion and
 * `Edges` class, the query classes and their scope, the create and update drafts, and the three hook states.
 */
internal object GeneratedMemberManifestBuilder {
    /**
     * Members present on `${name}Query` after combining the thin generated
     * subclass with [entkt.runtime.query.EntityQueryBuilder]. Generated and
     * inherited members both count: an edge-derived declaration cannot hide
     * a final inherited member any more than it can duplicate a declaration
     * emitted directly on the subclass.
     *
     * Hand-maintained mirror of `QueryGenerator` plus the runtime base's
     * visible member surface — the same contract the other artifact lists
     * in this file follow.
     */
    private val FIXED_QUERY_PROPERTIES: List<String> = listOf(
        "client",
        "driver",
        "entityQuery",
        "readQueryExecutor",
        "queryLimit",
        "queryOffset",
    )

    private val FIXED_QUERY_FUNCTIONS: List<String> = listOf(
        "all",
        "captureEntityQuery",
        "configure",
        "configureQuery",
        "firstOrNull",
        "limit",
        "offset",
        "orderBy",
        "readOne",
        "resolveEntityQuery",
        "newQuery",
        "traversalQuery",
        "whereAllForInternalUse",
        "where",
    )

    /** Builds the manifest of [schema]. Each of [helperEligibleM2M] adds an edge mutator to the update draft. */
    fun buildManifest(
        schema: EntSchema,
        helperEligibleM2M: List<HelperEligibleM2M> = emptyList(),
    ): GeneratedMemberManifest {
        val entityName = schema.entityName
        val scalars = scalarFields(schema)
        val mutableScalars = scalars.filter { !it.immutable }
        val fks = computeEdgeFks(schema)
        val mutableFks = fks.filter { !it.immutable }
        // Non-belongsTo edges (hasMany / hasOne / M2M) — collected to
        // detect collisions with FK property names on the entity class.
        val nonFkEdges = schema.edges().filter { it.kind !is EdgeKind.BelongsTo }

        val memberLists = listOf(
            buildEntityClassMembers(entityName, scalars, fks, nonFkEdges),
            buildEdgesClassMembers(entityName, schema.edges()),
            buildQueryClassMembers(entityName, schema.edges()),
            buildEntityCompanionMembers(entityName, scalars, fks, schema.edges()),
            buildCreateDraftMembers(entityName, scalars, fks),
            buildUpdateDraftMembers(entityName, mutableScalars, mutableFks, helperEligibleM2M),
            buildBeforeSaveStateMembers(entityName, mutableScalars, mutableFks),
            buildBeforeCreateStateMembers(entityName, scalars, fks),
            buildBeforeUpdateStateMembers(entityName, mutableScalars, mutableFks),
        )

        return GeneratedMemberManifest(entityName, memberLists.flatten())
    }

    // ── Artifact names ────────────────────────────────────────────────

    private fun entityArtifact(name: String): String = name
    private fun companionArtifact(name: String): String = "$name.Companion"
    private fun edgesArtifact(name: String): String = "$name.Edges"
    private fun queryArtifact(name: String): String = "${name}Query"
    private fun createDraftArtifact(name: String): String = "${name}CreateDraft"
    private fun updateDraftArtifact(name: String): String = "${name}UpdateDraft"
    private fun beforeSaveStateArtifact(name: String): String = "${name}BeforeSaveState"
    private fun beforeCreateStateArtifact(name: String): String = "${name}BeforeCreateState"
    private fun beforeUpdateStateArtifact(name: String): String = "${name}BeforeUpdateState"

    // ── Name derivation helpers ───────────────────────────────────────

    private fun unsetMethodName(propertyName: String): String =
        "unset${propertyName.replaceFirstChar { it.uppercaseChar() }}"

    private fun setMethodName(propertyName: String): String =
        "set${propertyName.replaceFirstChar { it.uppercaseChar() }}"

    // ── Entity class ─────────────────────────────────────────────────

    private fun buildEntityClassMembers(
        entityName: String,
        scalars: List<entkt.schema.Field>,
        fks: List<EdgeFk>,
        nonFkEdges: List<entkt.schema.Edge>,
    ): List<GeneratedMember> {
        val artifact = entityArtifact(entityName)

        // Fixed members on the entity data class.
        val fixedMembers = listOf(
            GeneratedMember(artifact, "id", GeneratedMemberKind.PROPERTY, "fixed entity primary-key property"),
            GeneratedMember(artifact, "edges", GeneratedMemberKind.PROPERTY, "fixed entity edges accessor"),
        )

        // Data-class synthesized members. Kotlin generates these from
        // the entity's primary constructor; user-declared property
        // names that collide with them produce confusing compile
        // errors, so cover `copy` and `componentN` explicitly.
        val synthesizedMembers = listOf(
            GeneratedMember(artifact, "copy", GeneratedMemberKind.FUNCTION, "data-class synthesized copy"),
            GeneratedMember(artifact, "equals", GeneratedMemberKind.FUNCTION, "data-class synthesized equals"),
            GeneratedMember(artifact, "hashCode", GeneratedMemberKind.FUNCTION, "data-class synthesized hashCode"),
            GeneratedMember(artifact, "toString", GeneratedMemberKind.FUNCTION, "data-class synthesized toString"),
        )

        // componentN: the entity data class's primary constructor has
        // one slot per scalar field + one slot per FK + the id, PLUS
        // one trailing `edges` slot when the schema has any edges
        // (EntityGenerator.kt:216 appends the edges parameter when an
        // Edges inner class is generated, which happens iff
        // schema.edges() is non-empty). Synthesized component
        // functions match constructor order, so we enumerate
        // `component1`..`componentK` for K equal to the constructor
        // arity.
        val hasEdgesSlot = nonFkEdges.isNotEmpty() || fks.isNotEmpty()
        val componentCount = 1 + scalars.size + fks.size + (if (hasEdgesSlot) 1 else 0)
        val componentFunctions = (1..componentCount).map { i ->
            GeneratedMember(artifact, "component$i", GeneratedMemberKind.FUNCTION, "data-class synthesized component$i")
        }

        // Scalar field properties (excluding FK-backing columns,
        // which appear via the FK property).
        val fieldProperties = scalars.map { field ->
            GeneratedMember(
                artifact,
                field.apiName,
                GeneratedMemberKind.PROPERTY,
                "field '${field.apiName}'",
            )
        }

        // FK properties. Implicit FKs are named `${edgeDeclaration}Id`;
        // field-backed FKs take the backing field's declaration name.
        // The critical collision is when a
        // scalar field's generated property name equals an FK's
        // generated property name on the same entity.
        val foreignKeyProperties = fks.map { fk ->
            GeneratedMember(
                artifact,
                fk.propertyName,
                GeneratedMemberKind.PROPERTY,
                if (fk.isFieldBacked) "FK for field-backed edge '${fk.edgeApiName}'"
                else "FK for edge '${fk.edgeApiName}'",
            )
        }

        // Non-belongsTo edges (hasMany / hasOne / M2M) accessors live on
        // `${Entity}Edges`, not on the entity class, so they don't conflict
        // here — see buildEdgesClassMembers for that artifact.
        return fixedMembers + synthesizedMembers + componentFunctions + fieldProperties + foreignKeyProperties
    }

    // ── Entity Edges class ───────────────────────────────────────────

    /**
     * `${name}Edges` — one `EdgeState` property per declared edge, named by
     * the edge's Kotlin declaration, plus the data-class members Kotlin
     * synthesizes from them.
     *
     * This artifact matters because edge member names are now the schema
     * author's Kotlin declarations rather than storage-derived strings, so
     * an edge declared `copy` or `component1` reaches a synthesized member
     * and produces a confusing compile error in generated source.
     *
     * Emitted only when the schema declares at least one edge —
     * EntityGenerator generates the inner class under the same condition.
     */
    private fun buildEdgesClassMembers(
        entityName: String,
        allEdges: List<entkt.schema.Edge>,
    ): List<GeneratedMember> {
        if (allEdges.isEmpty()) {
            return emptyList()
        }

        val artifact = edgesArtifact(entityName)

        val synthesizedMembers = listOf(
            GeneratedMember(artifact, "copy", GeneratedMemberKind.FUNCTION, "data-class synthesized copy"),
            GeneratedMember(artifact, "equals", GeneratedMemberKind.FUNCTION, "data-class synthesized equals"),
            GeneratedMember(artifact, "hashCode", GeneratedMemberKind.FUNCTION, "data-class synthesized hashCode"),
            GeneratedMember(artifact, "toString", GeneratedMemberKind.FUNCTION, "data-class synthesized toString"),
        )
        val componentFunctions = (1..allEdges.size).map { i ->
            GeneratedMember(artifact, "component$i", GeneratedMemberKind.FUNCTION, "data-class synthesized component$i")
        }

        val edgeProperties = allEdges.map { edge ->
            GeneratedMember(
                artifact,
                edge.apiName,
                GeneratedMemberKind.PROPERTY,
                "edge '${edge.apiName}'",
            )
        }

        return synthesizedMembers + componentFunctions + edgeProperties
    }

    // ── Query class ──────────────────────────────────────────────────

    /** Reserve names on both immutable query families and their shared mutable configuration scope. */
    private fun buildQueryClassMembers(
        entityName: String,
        allEdges: List<entkt.schema.Edge>,
    ): List<GeneratedMember> {
        val queries = listOf(queryArtifact(entityName), "${entityName}ReadQuery")
        val scope = "${entityName}QueryScope"

        val lockingRead = GeneratedMember(
            queryArtifact(entityName),
            "forUpdate",
            GeneratedMemberKind.FUNCTION,
            "full-client locking read",
        )
        val fixedQueryMembers = queries.flatMap { query -> buildFixedQueryMembers(query) }
        val fixedScopeMembers = buildFixedQueryScopeMembers(scope)
        val edgeMembers = allEdges.flatMap { edge -> buildEdgeQueryMembers(edge, queries, scope) }

        return listOf(lockingRead) + fixedQueryMembers + fixedScopeMembers + edgeMembers
    }

    /** The fixed members of one query class. */
    private fun buildFixedQueryMembers(query: String): List<GeneratedMember> {
        val fixedProperties = FIXED_QUERY_PROPERTIES.map { fixed ->
            GeneratedMember(query, fixed, GeneratedMemberKind.PROPERTY, "fixed query member")
        }
        val fixedFunctions = FIXED_QUERY_FUNCTIONS.map { fixed ->
            GeneratedMember(query, fixed, GeneratedMemberKind.FUNCTION, "fixed query member")
        }

        return fixedProperties + fixedFunctions
    }

    /** The fixed members of the query configuration scope. */
    private fun buildFixedQueryScopeMembers(scope: String): List<GeneratedMember> {
        val propertyNames = listOf("client", "driver", "self")
        val functionNames =
            listOf("where", "orderBy", "limit", "offset", "combinedPredicate", "loadEdge", "buildForInternalUse")

        val fixedProperties = propertyNames.map { fixed ->
            GeneratedMember(scope, fixed, GeneratedMemberKind.PROPERTY, "fixed query-scope member")
        }
        val fixedFunctions = functionNames.map { fixed ->
            GeneratedMember(scope, fixed, GeneratedMemberKind.FUNCTION, "fixed query-scope member")
        }

        return fixedProperties + fixedFunctions
    }

    /** The traversal each query class declares for [edge], then the load function the scope declares for it. */
    private fun buildEdgeQueryMembers(
        edge: entkt.schema.Edge,
        queries: List<String>,
        scope: String,
    ): List<GeneratedMember> {
        val stem = edge.apiName.generatedStem()
        val identity = "edge declared '${edge.apiName}' (storage '${edge.name}')"

        val traversals = queries.map { query ->
            GeneratedMember(query, "query$stem", GeneratedMemberKind.FUNCTION, "traversal for $identity")
        }
        val edgeLoad = GeneratedMember(scope, "load$stem", GeneratedMemberKind.FUNCTION, "edge load for $identity")

        return traversals + edgeLoad
    }

    // ── Entity companion ─────────────────────────────────────────────

    private fun buildEntityCompanionMembers(
        entityName: String,
        scalars: List<entkt.schema.Field>,
        fks: List<EdgeFk>,
        allEdges: List<entkt.schema.Edge>,
    ): List<GeneratedMember> {
        val artifact = companionArtifact(entityName)

        // Fixed companion members.
        val fixedMembers = listOf(
            GeneratedMember(artifact, "fromRow", GeneratedMemberKind.FUNCTION, "fixed entity companion decoder"),
            GeneratedMember(artifact, "TABLE", GeneratedMemberKind.PROPERTY, "fixed entity companion TABLE"),
            GeneratedMember(artifact, "SCHEMA", GeneratedMemberKind.PROPERTY, "fixed entity companion SCHEMA"),
        )

        // The id column ref — see EntityGenerator.buildIdColumnRef.
        // Always named exactly "id" since the id column is always the
        // schema's primary key.
        val idColumnRef = GeneratedMember(artifact, "id", GeneratedMemberKind.PROPERTY, "id column ref")

        // One column ref per scalar field (EntityGenerator.buildFieldColumnRef
        // uses field.apiName for the property name).
        val fieldColumnRefs = scalars.map { field ->
            GeneratedMember(
                artifact,
                field.apiName,
                GeneratedMemberKind.PROPERTY,
                "column ref for field '${field.apiName}'",
            )
        }

        // One column ref per FK (EntityGenerator.buildEdgeColumnRef
        // uses fk.propertyName).
        val foreignKeyColumnRefs = fks.map { fk ->
            GeneratedMember(
                artifact,
                fk.propertyName,
                GeneratedMemberKind.PROPERTY,
                "column ref for FK edge '${fk.edgeApiName}'",
            )
        }

        // One edge ref per edge — including non-belongsTo edges
        // (EntityGenerator.buildEdgeRef uses edge.apiName).
        // The edge refs are how the runtime walks `has` / `exists`
        // predicates, so every declared edge contributes one.
        val edgeRefs = allEdges.map { edge ->
            GeneratedMember(
                artifact,
                edge.apiName,
                GeneratedMemberKind.PROPERTY,
                "edge ref for edge '${edge.apiName}'",
            )
        }

        return fixedMembers + idColumnRef + fieldColumnRefs + foreignKeyColumnRefs + edgeRefs
    }

    // ── Mutation interface (the shared writable surface) ─────────────

    // ── Create draft ─────────────────────────────────────────────────

    private fun buildCreateDraftMembers(
        entityName: String,
        allScalars: List<entkt.schema.Field>,
        allFks: List<EdgeFk>,
    ): List<GeneratedMember> {
        val artifact = createDraftArtifact(entityName)
        val fixedMembers = listOf(
            GeneratedMember(
                artifact,
                "assignedFields",
                GeneratedMemberKind.PROPERTY,
                "create-draft assignment tracker",
            ),
            GeneratedMember(
                artifact,
                "isSet",
                GeneratedMemberKind.FUNCTION,
                "create-draft assignment inspection",
            ),
        )

        // Create allows setting every scalar field (mutable + immutable)
        // and every FK (mutable + immutable). Immutability is a
        // "no UPDATE writes" rule, not a "no CREATE writes" rule.
        val fieldSetters = allScalars.map { field ->
            GeneratedMember(
                artifact,
                field.apiName,
                GeneratedMemberKind.MUTABLE_PROPERTY,
                "field '${field.apiName}' setter",
            )
        }
        val foreignKeySetters = allFks.map { fk ->
            GeneratedMember(
                artifact,
                fk.propertyName,
                GeneratedMemberKind.MUTABLE_PROPERTY,
                "FK setter for edge '${fk.edgeApiName}'",
            )
        }

        return fixedMembers + fieldSetters + foreignKeySetters
    }

    // ── Update draft ─────────────────────────────────────────────────

    private fun buildUpdateDraftMembers(
        entityName: String,
        mutableScalars: List<entkt.schema.Field>,
        mutableFks: List<EdgeFk>,
        helperEligibleM2M: List<HelperEligibleM2M>,
    ): List<GeneratedMember> {
        val artifact = updateDraftArtifact(entityName)

        val assignmentTracker = GeneratedMember(
            artifact,
            "dirtyFields",
            GeneratedMemberKind.PROPERTY,
            "fixed update-draft assignment tracker",
        )

        val fieldSetters = mutableScalars.map { field ->
            GeneratedMember(
                artifact,
                field.apiName,
                GeneratedMemberKind.MUTABLE_PROPERTY,
                "field '${field.apiName}' setter",
            )
        }
        val foreignKeySetters = mutableFks.map { fk ->
            GeneratedMember(
                artifact,
                fk.propertyName,
                GeneratedMemberKind.MUTABLE_PROPERTY,
                "FK setter for edge '${fk.edgeApiName}'",
            )
        }

        // Link-table M2M mutators live on the public update draft. Hook states
        // expose only the captured PendingEdgeOps snapshot.
        val edgeMutators = helperEligibleM2M.map { m2m ->
            GeneratedMember(
                artifact,
                m2m.mutatorPropertyName,
                GeneratedMemberKind.PROPERTY,
                "M2M edge mutator for edge '${m2m.mutatorPropertyName}'",
            )
        }

        return listOf(assignmentTracker) + fieldSetters + foreignKeySetters + edgeMutators
    }

    // ── Create mutation view ─────────────────────────────────────────

    private fun buildBeforeSaveStateMembers(
        entityName: String,
        mutableScalars: List<entkt.schema.Field>,
        mutableFks: List<EdgeFk>,
    ): List<GeneratedMember> {
        return buildStateAssignmentMembers(
            beforeSaveStateArtifact(entityName),
            mutableScalars,
            mutableFks,
        )
    }

    // ── Update mutation view ─────────────────────────────────────────

    private fun buildBeforeCreateStateMembers(
        entityName: String,
        scalars: List<entkt.schema.Field>,
        fks: List<EdgeFk>,
    ): List<GeneratedMember> {
        val artifact = beforeCreateStateArtifact(entityName)
        val contextMembers = listOf(
            GeneratedMember(artifact, "client", GeneratedMemberKind.PROPERTY, "fixed hook-scoped client"),
            GeneratedMember(artifact, "viewerContext", GeneratedMemberKind.PROPERTY, "fixed hook viewer context"),
        )
        val assignmentMembers = buildStateAssignmentMembers(artifact, scalars, fks)

        return contextMembers + assignmentMembers
    }

    private fun buildBeforeUpdateStateMembers(
        entityName: String,
        mutableScalars: List<entkt.schema.Field>,
        mutableFks: List<EdgeFk>,
    ): List<GeneratedMember> {
        val artifact = beforeUpdateStateArtifact(entityName)
        val contextMembers = listOf(
            GeneratedMember(artifact, "client", GeneratedMemberKind.PROPERTY, "fixed hook-scoped client"),
            GeneratedMember(artifact, "viewerContext", GeneratedMemberKind.PROPERTY, "fixed hook viewer context"),
            GeneratedMember(artifact, "before", GeneratedMemberKind.PROPERTY, "fixed pre-update entity"),
            GeneratedMember(artifact, "pendingEdges", GeneratedMemberKind.PROPERTY, "fixed pending-edge snapshot"),
        )
        val assignmentMembers = buildStateAssignmentMembers(artifact, mutableScalars, mutableFks)

        return contextMembers + assignmentMembers
    }

    private fun buildStateAssignmentMembers(
        artifact: String,
        scalars: List<entkt.schema.Field>,
        fks: List<EdgeFk>,
    ): List<GeneratedMember> {
        val copyHelpers = if (scalars.isNotEmpty() || fks.isNotEmpty()) {
            listOf(GeneratedMember(artifact, "copy", GeneratedMemberKind.FUNCTION, "private hook-state copy helper"))
        } else {
            emptyList()
        }
        val fieldMembers = scalars.flatMap { field ->
            buildStateAssignmentMembers(
                artifact,
                field.apiName,
                "field '${field.apiName}'",
            )
        }
        val foreignKeyMembers = fks.flatMap { fk ->
            buildStateAssignmentMembers(
                artifact,
                fk.propertyName,
                "FK for edge '${fk.edgeApiName}'",
            )
        }

        return copyHelpers + fieldMembers + foreignKeyMembers
    }

    private fun buildStateAssignmentMembers(
        artifact: String,
        propertyName: String,
        source: String,
    ): List<GeneratedMember> {
        return listOf(
            GeneratedMember(artifact, propertyName, GeneratedMemberKind.PROPERTY, "$source patch"),
            GeneratedMember(
                artifact,
                setMethodName(propertyName),
                GeneratedMemberKind.FUNCTION,
                "$source set transformation",
            ),
            GeneratedMember(
                artifact,
                unsetMethodName(propertyName),
                GeneratedMemberKind.FUNCTION,
                "$source unset transformation",
            ),
        )
    }
}
