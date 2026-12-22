package entkt.codegen.manifest

import entkt.codegen.apiName
import entkt.codegen.entityName
import entkt.codegen.generatedStem
import entkt.codegen.metadata.EdgeForeignKey
import entkt.codegen.metadata.LinkTableEdge
import entkt.schema.EdgeKind
import entkt.schema.EntSchema

/**
 * Builds the [GeneratedClassMemberManifest] of a schema: the members of the entity class, its companion and
 * `Edges` class, the query classes and their scope, the create and update drafts, and the three hook states.
 */
internal object GeneratedClassMemberManifestBuilder {
    /**
     * Members present on `${name}Query` after combining the thin generated
     * subclass with [entkt.runtime.query.EntityQueryBuilder]. Generated and
     * inherited members both count: an edge-derived declaration cannot hide
     * a final inherited member any more than it can duplicate a declaration
     * emitted directly on the subclass.
     *
     * Hand-maintained mirror of `QueryGenerator` plus the runtime base's
     * visible member surface — the same contract the other member lists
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

    /** Builds the manifest of [schema]. Each of [linkTableEdges] adds an edge mutator to the update draft. */
    fun buildManifest(
        schema: EntSchema,
        linkTableEdges: List<LinkTableEdge> = emptyList(),
    ): GeneratedClassMemberManifest {
        val entityName = schema.entityName
        val nonForeignKeyFields = schema.nonForeignKeyFields()
        val mutableNonForeignKeyFields = nonForeignKeyFields.filter { !it.immutable }
        val foreignKeys = EdgeForeignKey.allOf(schema)
        val mutableForeignKeys = foreignKeys.filter { !it.immutable }
        // Non-belongsTo edges (hasMany / hasOne / M2M) — collected to
        // detect collisions with FK property names on the entity class.
        val nonForeignKeyEdges = schema.edges().filter { it.kind !is EdgeKind.BelongsTo }

        val memberLists = listOf(
            buildEntityClassMembers(entityName, nonForeignKeyFields, foreignKeys, nonForeignKeyEdges),
            buildEdgesClassMembers(entityName, schema.edges()),
            buildQueryClassMembers(entityName, schema.edges()),
            buildEntityCompanionMembers(entityName, nonForeignKeyFields, foreignKeys, schema.edges()),
            buildCreateDraftMembers(entityName, nonForeignKeyFields, foreignKeys),
            buildUpdateDraftMembers(entityName, mutableNonForeignKeyFields, mutableForeignKeys, linkTableEdges),
            buildBeforeSaveStateMembers(entityName, mutableNonForeignKeyFields, mutableForeignKeys),
            buildBeforeCreateStateMembers(entityName, nonForeignKeyFields, foreignKeys),
            buildBeforeUpdateStateMembers(entityName, mutableNonForeignKeyFields, mutableForeignKeys),
        )

        return GeneratedClassMemberManifest(entityName, memberLists.flatten())
    }

    // ── Class names ───────────────────────────────────────────────────

    private fun entityClassName(name: String): String = name
    private fun companionClassName(name: String): String = "$name.Companion"
    private fun edgesClassName(name: String): String = "$name.Edges"
    private fun queryClassName(name: String): String = "${name}Query"
    private fun createDraftClassName(name: String): String = "${name}CreateDraft"
    private fun updateDraftClassName(name: String): String = "${name}UpdateDraft"
    private fun beforeSaveStateClassName(name: String): String = "${name}BeforeSaveState"
    private fun beforeCreateStateClassName(name: String): String = "${name}BeforeCreateState"
    private fun beforeUpdateStateClassName(name: String): String = "${name}BeforeUpdateState"

    // ── Name derivation helpers ───────────────────────────────────────

    private fun unsetMethodName(propertyName: String): String =
        "unset${propertyName.replaceFirstChar { it.uppercaseChar() }}"

    private fun setMethodName(propertyName: String): String =
        "set${propertyName.replaceFirstChar { it.uppercaseChar() }}"

    // ── Entity class ─────────────────────────────────────────────────

    private fun buildEntityClassMembers(
        entityName: String,
        nonForeignKeyFields: List<entkt.schema.Field>,
        foreignKeys: List<EdgeForeignKey>,
        nonForeignKeyEdges: List<entkt.schema.Edge>,
    ): List<GeneratedClassMember> {
        val className = entityClassName(entityName)

        // Fixed members on the entity data class.
        val fixedMembers = listOf(
            GeneratedClassMember(
                className,
                "id",
                GeneratedClassMemberKind.PROPERTY,
                "fixed entity primary-key property",
                isFrameworkMember = true,
            ),
            GeneratedClassMember(
                className,
                "edges",
                GeneratedClassMemberKind.PROPERTY,
                "fixed entity edges accessor",
                isFrameworkMember = true,
            ),
        )

        // Data-class synthesized members. Kotlin generates these from
        // the entity's primary constructor; user-declared property
        // names that collide with them produce confusing compile
        // errors, so cover `copy` and `componentN` explicitly.
        val synthesizedMembers = listOf(
            GeneratedClassMember(
                className,
                "copy",
                GeneratedClassMemberKind.FUNCTION,
                "data-class synthesized copy",
                isFrameworkMember = true,
            ),
            GeneratedClassMember(
                className,
                "equals",
                GeneratedClassMemberKind.FUNCTION,
                "data-class synthesized equals",
                isFrameworkMember = true,
            ),
            GeneratedClassMember(
                className,
                "hashCode",
                GeneratedClassMemberKind.FUNCTION,
                "data-class synthesized hashCode",
                isFrameworkMember = true,
            ),
            GeneratedClassMember(
                className,
                "toString",
                GeneratedClassMemberKind.FUNCTION,
                "data-class synthesized toString",
                isFrameworkMember = true,
            ),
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
        val hasEdgesSlot = nonForeignKeyEdges.isNotEmpty() || foreignKeys.isNotEmpty()
        val componentCount = 1 + nonForeignKeyFields.size + foreignKeys.size + (if (hasEdgesSlot) 1 else 0)
        val componentFunctions = (1..componentCount).map { i ->
            GeneratedClassMember(
                className,
                "component$i",
                GeneratedClassMemberKind.FUNCTION,
                "data-class synthesized component$i",
                isFrameworkMember = true,
            )
        }

        // Scalar field properties (excluding FK-backing columns,
        // which appear via the FK property).
        val fieldProperties = nonForeignKeyFields.map { field ->
            GeneratedClassMember(
                className,
                field.apiName,
                GeneratedClassMemberKind.PROPERTY,
                "field '${field.apiName}'",
                isFrameworkMember = false,
            )
        }

        // FK properties. Implicit FKs are named `${edgeDeclaration}Id`;
        // field-backed FKs take the backing field's declaration name.
        // The critical collision is when a
        // scalar field's generated property name equals an FK's
        // generated property name on the same entity.
        val foreignKeyProperties = foreignKeys.map { foreignKey ->
            GeneratedClassMember(
                className,
                foreignKey.propertyName,
                GeneratedClassMemberKind.PROPERTY,
                if (foreignKey.isFieldBacked) "FK for field-backed edge '${foreignKey.edgeApiName}'"
                else "FK for edge '${foreignKey.edgeApiName}'",
                isFrameworkMember = false,
            )
        }

        // Non-belongsTo edges (hasMany / hasOne / M2M) accessors live on
        // `${Entity}Edges`, not on the entity class, so they don't conflict
        // here — see buildEdgesClassMembers for that class.
        return fixedMembers + synthesizedMembers + componentFunctions + fieldProperties + foreignKeyProperties
    }

    // ── Entity Edges class ───────────────────────────────────────────

    /**
     * `${name}Edges` — one `EdgeState` property per declared edge, named by
     * the edge's Kotlin declaration, plus the data-class members Kotlin
     * synthesizes from them.
     *
     * This class matters because edge member names are now the schema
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
    ): List<GeneratedClassMember> {
        if (allEdges.isEmpty()) {
            return emptyList()
        }

        val className = edgesClassName(entityName)

        val synthesizedMembers = listOf(
            GeneratedClassMember(
                className,
                "copy",
                GeneratedClassMemberKind.FUNCTION,
                "data-class synthesized copy",
                isFrameworkMember = true,
            ),
            GeneratedClassMember(
                className,
                "equals",
                GeneratedClassMemberKind.FUNCTION,
                "data-class synthesized equals",
                isFrameworkMember = true,
            ),
            GeneratedClassMember(
                className,
                "hashCode",
                GeneratedClassMemberKind.FUNCTION,
                "data-class synthesized hashCode",
                isFrameworkMember = true,
            ),
            GeneratedClassMember(
                className,
                "toString",
                GeneratedClassMemberKind.FUNCTION,
                "data-class synthesized toString",
                isFrameworkMember = true,
            ),
        )
        val componentFunctions = (1..allEdges.size).map { i ->
            GeneratedClassMember(
                className,
                "component$i",
                GeneratedClassMemberKind.FUNCTION,
                "data-class synthesized component$i",
                isFrameworkMember = true,
            )
        }

        val edgeProperties = allEdges.map { edge ->
            GeneratedClassMember(
                className,
                edge.apiName,
                GeneratedClassMemberKind.PROPERTY,
                "edge '${edge.apiName}'",
                isFrameworkMember = false,
            )
        }

        return synthesizedMembers + componentFunctions + edgeProperties
    }

    // ── Query class ──────────────────────────────────────────────────

    /** Reserve names on both immutable query families and their shared mutable configuration scope. */
    private fun buildQueryClassMembers(
        entityName: String,
        allEdges: List<entkt.schema.Edge>,
    ): List<GeneratedClassMember> {
        val queries = listOf(queryClassName(entityName), "${entityName}ReadQuery")
        val scope = "${entityName}QueryScope"

        val lockingRead = GeneratedClassMember(
            queryClassName(entityName),
            "forUpdate",
            GeneratedClassMemberKind.FUNCTION,
            "fixed full-client locking read",
            isFrameworkMember = true,
        )
        val fixedQueryMembers = queries.flatMap { query -> buildFixedQueryMembers(query) }
        val fixedScopeMembers = buildFixedQueryScopeMembers(scope)
        val edgeMembers = allEdges.flatMap { edge -> buildEdgeQueryMembers(edge, queries, scope) }

        return listOf(lockingRead) + fixedQueryMembers + fixedScopeMembers + edgeMembers
    }

    /** The fixed members of one query class. */
    private fun buildFixedQueryMembers(query: String): List<GeneratedClassMember> {
        val fixedProperties = FIXED_QUERY_PROPERTIES.map { fixed ->
            GeneratedClassMember(
                query,
                fixed,
                GeneratedClassMemberKind.PROPERTY,
                "fixed query member",
                isFrameworkMember = true,
            )
        }
        val fixedFunctions = FIXED_QUERY_FUNCTIONS.map { fixed ->
            GeneratedClassMember(
                query,
                fixed,
                GeneratedClassMemberKind.FUNCTION,
                "fixed query member",
                isFrameworkMember = true,
            )
        }

        return fixedProperties + fixedFunctions
    }

    /** The fixed members of the query configuration scope. */
    private fun buildFixedQueryScopeMembers(scope: String): List<GeneratedClassMember> {
        val propertyNames = listOf("client", "driver", "self")
        val functionNames =
            listOf("where", "orderBy", "limit", "offset", "combinedPredicate", "loadEdge", "buildForInternalUse")

        val fixedProperties = propertyNames.map { fixed ->
            GeneratedClassMember(
                scope,
                fixed,
                GeneratedClassMemberKind.PROPERTY,
                "fixed query-scope member",
                isFrameworkMember = true,
            )
        }
        val fixedFunctions = functionNames.map { fixed ->
            GeneratedClassMember(
                scope,
                fixed,
                GeneratedClassMemberKind.FUNCTION,
                "fixed query-scope member",
                isFrameworkMember = true,
            )
        }

        return fixedProperties + fixedFunctions
    }

    /** The traversal each query class declares for [edge], then the load function the scope declares for it. */
    private fun buildEdgeQueryMembers(
        edge: entkt.schema.Edge,
        queries: List<String>,
        scope: String,
    ): List<GeneratedClassMember> {
        val stem = edge.apiName.generatedStem()
        val identity = "edge declared '${edge.apiName}' (storage '${edge.name}')"

        val traversals = queries.map { query ->
            GeneratedClassMember(
                query,
                "query$stem",
                GeneratedClassMemberKind.FUNCTION,
                "traversal for $identity",
                isFrameworkMember = false,
            )
        }
        val edgeLoad = GeneratedClassMember(
            scope,
            "load$stem",
            GeneratedClassMemberKind.FUNCTION,
            "edge load for $identity",
            isFrameworkMember = false,
        )

        return traversals + edgeLoad
    }

    // ── Entity companion ─────────────────────────────────────────────

    private fun buildEntityCompanionMembers(
        entityName: String,
        nonForeignKeyFields: List<entkt.schema.Field>,
        foreignKeys: List<EdgeForeignKey>,
        allEdges: List<entkt.schema.Edge>,
    ): List<GeneratedClassMember> {
        val className = companionClassName(entityName)

        // Fixed companion members.
        val fixedMembers = listOf(
            GeneratedClassMember(
                className,
                "fromRow",
                GeneratedClassMemberKind.FUNCTION,
                "fixed entity companion decoder",
                isFrameworkMember = true,
            ),
            GeneratedClassMember(
                className,
                "TABLE",
                GeneratedClassMemberKind.PROPERTY,
                "fixed entity companion TABLE",
                isFrameworkMember = true,
            ),
            GeneratedClassMember(
                className,
                "SCHEMA",
                GeneratedClassMemberKind.PROPERTY,
                "fixed entity companion SCHEMA",
                isFrameworkMember = true,
            ),
        )

        // The id column ref — see EntityGenerator.buildIdColumnRef.
        // Always named exactly "id" since the id column is always the
        // schema's primary key.
        val idColumnRef = GeneratedClassMember(
            className,
            "id",
            GeneratedClassMemberKind.PROPERTY,
            "fixed id column ref",
            isFrameworkMember = true,
        )

        // One column ref per scalar field (EntityGenerator.buildFieldColumnRef
        // uses field.apiName for the property name).
        val fieldColumnRefs = nonForeignKeyFields.map { field ->
            GeneratedClassMember(
                className,
                field.apiName,
                GeneratedClassMemberKind.PROPERTY,
                "column ref for field '${field.apiName}'",
                isFrameworkMember = false,
            )
        }

        // One column ref per FK (EntityGenerator.buildEdgeColumnRef
        // uses foreignKey.propertyName).
        val foreignKeyColumnRefs = foreignKeys.map { foreignKey ->
            GeneratedClassMember(
                className,
                foreignKey.propertyName,
                GeneratedClassMemberKind.PROPERTY,
                "column ref for FK edge '${foreignKey.edgeApiName}'",
                isFrameworkMember = false,
            )
        }

        // One edge ref per edge — including non-belongsTo edges
        // (EntityGenerator.buildEdgeRef uses edge.apiName).
        // The edge refs are how the runtime walks `has` / `exists`
        // predicates, so every declared edge contributes one.
        val edgeRefs = allEdges.map { edge ->
            GeneratedClassMember(
                className,
                edge.apiName,
                GeneratedClassMemberKind.PROPERTY,
                "edge ref for edge '${edge.apiName}'",
                isFrameworkMember = false,
            )
        }

        return fixedMembers + idColumnRef + fieldColumnRefs + foreignKeyColumnRefs + edgeRefs
    }

    // ── Mutation interface (the shared writable surface) ─────────────

    // ── Create draft ─────────────────────────────────────────────────

    private fun buildCreateDraftMembers(
        entityName: String,
        allNonForeignKeyFields: List<entkt.schema.Field>,
        allForeignKeys: List<EdgeForeignKey>,
    ): List<GeneratedClassMember> {
        val className = createDraftClassName(entityName)
        val fixedMembers = listOf(
            GeneratedClassMember(
                className,
                "assignedFields",
                GeneratedClassMemberKind.PROPERTY,
                "fixed create-draft assignment tracker",
                isFrameworkMember = true,
            ),
            GeneratedClassMember(
                className,
                "isSet",
                GeneratedClassMemberKind.FUNCTION,
                "fixed create-draft assignment inspection",
                isFrameworkMember = true,
            ),
        )

        // Create allows setting every scalar field (mutable + immutable)
        // and every FK (mutable + immutable). Immutability is a
        // "no UPDATE writes" rule, not a "no CREATE writes" rule.
        val fieldSetters = allNonForeignKeyFields.map { field ->
            GeneratedClassMember(
                className,
                field.apiName,
                GeneratedClassMemberKind.MUTABLE_PROPERTY,
                "field '${field.apiName}' setter",
                isFrameworkMember = false,
            )
        }
        val foreignKeySetters = allForeignKeys.map { foreignKey ->
            GeneratedClassMember(
                className,
                foreignKey.propertyName,
                GeneratedClassMemberKind.MUTABLE_PROPERTY,
                "FK setter for edge '${foreignKey.edgeApiName}'",
                isFrameworkMember = false,
            )
        }

        return fixedMembers + fieldSetters + foreignKeySetters
    }

    // ── Update draft ─────────────────────────────────────────────────

    private fun buildUpdateDraftMembers(
        entityName: String,
        mutableNonForeignKeyFields: List<entkt.schema.Field>,
        mutableForeignKeys: List<EdgeForeignKey>,
        linkTableEdges: List<LinkTableEdge>,
    ): List<GeneratedClassMember> {
        val className = updateDraftClassName(entityName)

        val assignmentTracker = GeneratedClassMember(
            className,
            "dirtyFields",
            GeneratedClassMemberKind.PROPERTY,
            "fixed update-draft assignment tracker",
            isFrameworkMember = true,
        )

        val fieldSetters = mutableNonForeignKeyFields.map { field ->
            GeneratedClassMember(
                className,
                field.apiName,
                GeneratedClassMemberKind.MUTABLE_PROPERTY,
                "field '${field.apiName}' setter",
                isFrameworkMember = false,
            )
        }
        val foreignKeySetters = mutableForeignKeys.map { foreignKey ->
            GeneratedClassMember(
                className,
                foreignKey.propertyName,
                GeneratedClassMemberKind.MUTABLE_PROPERTY,
                "FK setter for edge '${foreignKey.edgeApiName}'",
                isFrameworkMember = false,
            )
        }

        // Link-table M2M mutators live on the public update draft. Hook states
        // expose only the captured PendingEdgeOps snapshot.
        val edgeMutators = linkTableEdges.map { linkTableEdge ->
            GeneratedClassMember(
                className,
                linkTableEdge.mutatorPropertyName,
                GeneratedClassMemberKind.PROPERTY,
                "M2M edge mutator for edge '${linkTableEdge.mutatorPropertyName}'",
                isFrameworkMember = false,
            )
        }

        return listOf(assignmentTracker) + fieldSetters + foreignKeySetters + edgeMutators
    }

    // ── Create mutation view ─────────────────────────────────────────

    private fun buildBeforeSaveStateMembers(
        entityName: String,
        mutableNonForeignKeyFields: List<entkt.schema.Field>,
        mutableForeignKeys: List<EdgeForeignKey>,
    ): List<GeneratedClassMember> {
        return buildStateAssignmentMembers(
            beforeSaveStateClassName(entityName),
            mutableNonForeignKeyFields,
            mutableForeignKeys,
        )
    }

    // ── Update mutation view ─────────────────────────────────────────

    private fun buildBeforeCreateStateMembers(
        entityName: String,
        nonForeignKeyFields: List<entkt.schema.Field>,
        foreignKeys: List<EdgeForeignKey>,
    ): List<GeneratedClassMember> {
        val className = beforeCreateStateClassName(entityName)
        val contextMembers = listOf(
            GeneratedClassMember(
                className,
                "client",
                GeneratedClassMemberKind.PROPERTY,
                "fixed hook-scoped client",
                isFrameworkMember = true,
            ),
            GeneratedClassMember(
                className,
                "viewerContext",
                GeneratedClassMemberKind.PROPERTY,
                "fixed hook viewer context",
                isFrameworkMember = true,
            ),
        )
        val assignmentMembers = buildStateAssignmentMembers(className, nonForeignKeyFields, foreignKeys)

        return contextMembers + assignmentMembers
    }

    private fun buildBeforeUpdateStateMembers(
        entityName: String,
        mutableNonForeignKeyFields: List<entkt.schema.Field>,
        mutableForeignKeys: List<EdgeForeignKey>,
    ): List<GeneratedClassMember> {
        val className = beforeUpdateStateClassName(entityName)
        val contextMembers = listOf(
            GeneratedClassMember(
                className,
                "client",
                GeneratedClassMemberKind.PROPERTY,
                "fixed hook-scoped client",
                isFrameworkMember = true,
            ),
            GeneratedClassMember(
                className,
                "viewerContext",
                GeneratedClassMemberKind.PROPERTY,
                "fixed hook viewer context",
                isFrameworkMember = true,
            ),
            GeneratedClassMember(
                className,
                "before",
                GeneratedClassMemberKind.PROPERTY,
                "fixed pre-update entity",
                isFrameworkMember = true,
            ),
            GeneratedClassMember(
                className,
                "pendingEdges",
                GeneratedClassMemberKind.PROPERTY,
                "fixed pending-edge snapshot",
                isFrameworkMember = true,
            ),
        )
        val assignmentMembers = buildStateAssignmentMembers(className, mutableNonForeignKeyFields, mutableForeignKeys)

        return contextMembers + assignmentMembers
    }

    private fun buildStateAssignmentMembers(
        className: String,
        nonForeignKeyFields: List<entkt.schema.Field>,
        foreignKeys: List<EdgeForeignKey>,
    ): List<GeneratedClassMember> {
        val copyHelpers = if (nonForeignKeyFields.isNotEmpty() || foreignKeys.isNotEmpty()) {
            listOf(
                GeneratedClassMember(
                    className,
                    "copy",
                    GeneratedClassMemberKind.FUNCTION,
                    "fixed hook-state copy helper",
                    isFrameworkMember = true,
                ),
            )
        } else {
            emptyList()
        }
        val fieldMembers = nonForeignKeyFields.flatMap { field ->
            buildStateAssignmentMembers(
                className,
                field.apiName,
                "field '${field.apiName}'",
            )
        }
        val foreignKeyMembers = foreignKeys.flatMap { foreignKey ->
            buildStateAssignmentMembers(
                className,
                foreignKey.propertyName,
                "FK for edge '${foreignKey.edgeApiName}'",
            )
        }

        return copyHelpers + fieldMembers + foreignKeyMembers
    }

    private fun buildStateAssignmentMembers(
        className: String,
        propertyName: String,
        source: String,
    ): List<GeneratedClassMember> {
        return listOf(
            GeneratedClassMember(
                className,
                propertyName,
                GeneratedClassMemberKind.PROPERTY,
                "$source patch",
                isFrameworkMember = false,
            ),
            GeneratedClassMember(
                className,
                setMethodName(propertyName),
                GeneratedClassMemberKind.FUNCTION,
                "$source set transformation",
                isFrameworkMember = false,
            ),
            GeneratedClassMember(
                className,
                unsetMethodName(propertyName),
                GeneratedClassMemberKind.FUNCTION,
                "$source unset transformation",
                isFrameworkMember = false,
            ),
        )
    }
}
