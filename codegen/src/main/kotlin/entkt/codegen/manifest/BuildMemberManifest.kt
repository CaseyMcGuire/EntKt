package entkt.codegen.manifest

import entkt.codegen.apiName
import entkt.codegen.entityName
import entkt.codegen.generatedStem
import entkt.codegen.metadata.EdgeFk
import entkt.codegen.metadata.HelperEligibleM2M
import entkt.codegen.metadata.buildBelongsToForeignKeyMetadata
import entkt.codegen.metadata.scalarFields
import entkt.schema.EdgeKind
import entkt.schema.EntSchema

/**
 * Walk a schema's resolved metadata and populate a
 * [GeneratedMemberManifest] with every name the codegen will emit
 * on each artifact in the V1 coverage scope. generated-member collision checks
 * implementation; detects collisions against this output.
 *
 * V1 coverage:
 *
 * - **entity data class** (`${name}`) — scalar field properties,
 *   FK properties, fixed `id` / `edges` accessors, data-class
 *   synthesized members (`copy`, `equals`, `hashCode`, `toString`,
 *   `componentN` covering id + scalars + fks + the trailing
 *   `edges` constructor slot when the schema has any edges).
 * - **entity companion** (`${name}.Companion`) — fixed `fromRow` /
 *   `TABLE` / `SCHEMA`, plus the id column ref, one column ref
 *   per scalar field (`field.apiName`), one column ref
 *   per FK (`fk.propertyName`), and one edge ref per edge
 *   (`edge.apiName`).
 * - **query classes** (`${name}Query` / `${name}ReadQuery`) — the fixed query surface plus
 *   `query{Stem}` per declared edge; the separate `${name}QueryScope`
 *   exposes configuration and `load{Stem}` members.
 * - **entity Edges class** (`${name}.Edges`) — one property per
 *   declared edge (`edge.apiName`) plus the data-class synthesized
 *   members. Only present when the schema declares edges.
 * - **create draft** (`${name}CreateDraft`) — every scalar and FK
 *   setter plus explicit-assignment inspection.
 * - **update draft** (`${name}UpdateDraft`) — mutable scalar field
 *   setters, mutable FK setters, helper-eligible M2M mutator
 *   properties, and private assignment tracking.
 * - **before-save state** (`${name}BeforeSaveState`) — immutable
 *   mutable-field/FK patches and functional transformations.
 * - **before-create state** (`${name}BeforeCreateState`) — fixed client and
 *   viewer context, every scalar/FK patch, and functional transformations.
 * - **before-update state** (`${name}BeforeUpdateState`) — fixed client,
 *   viewer context, prior entity, and pending-edge context plus mutable
 *   scalar/FK patches and functional transformations.
 *
 * Storage names (DB column names, table names) are intentionally
 * absent — those don't share a Kotlin member namespace with
 * generated source members, and they're validated separately.
 */
internal fun buildMemberManifest(
    schema: EntSchema,
    helperEligibleM2M: List<HelperEligibleM2M> = emptyList(),
): GeneratedMemberManifest {
    val entityName = schema.entityName
    val manifest = GeneratedMemberManifest(entityName)

    val scalars = scalarFields(schema)
    val mutableScalars = scalars.filter { !it.immutable }
    val fks = buildBelongsToForeignKeyMetadata(schema)
    val mutableFks = fks.filter { !it.immutable }
    // Non-belongsTo edges (hasMany / hasOne / M2M) — collected to
    // detect collisions with FK property names on the entity class.
    val nonFkEdges = schema.edges().filter { it.kind !is EdgeKind.BelongsTo }

    addEntityClassMembers(manifest, entityName, scalars, fks, nonFkEdges)
    addEdgesClassMembers(manifest, entityName, schema.edges())
    addQueryClassMembers(manifest, entityName, schema.edges())
    addEntityCompanionMembers(manifest, entityName, scalars, fks, schema.edges())
    addCreateDraftMembers(manifest, entityName, scalars, fks)
    addUpdateDraftMembers(manifest, entityName, mutableScalars, mutableFks, helperEligibleM2M)
    addBeforeSaveStateMembers(manifest, entityName, mutableScalars, mutableFks)
    addBeforeCreateStateMembers(manifest, entityName, scalars, fks)
    addBeforeUpdateStateMembers(manifest, entityName, mutableScalars, mutableFks)

    return manifest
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

private fun addEntityClassMembers(
    manifest: GeneratedMemberManifest,
    entityName: String,
    scalars: List<entkt.schema.Field>,
    fks: List<EdgeFk>,
    nonFkEdges: List<entkt.schema.Edge>,
) {
    val artifact = entityArtifact(entityName)

    // Fixed members on the entity data class.
    manifest.add(artifact, "id", GeneratedMemberKind.PROPERTY, "fixed entity primary-key property")
    manifest.add(artifact, "edges", GeneratedMemberKind.PROPERTY, "fixed entity edges accessor")

    // Data-class synthesized members. Kotlin generates these from
    // the entity's primary constructor; user-declared property
    // names that collide with them produce confusing compile
    // errors, so cover `copy` and `componentN` explicitly.
    manifest.add(artifact, "copy", GeneratedMemberKind.FUNCTION, "data-class synthesized copy")
    manifest.add(artifact, "equals", GeneratedMemberKind.FUNCTION, "data-class synthesized equals")
    manifest.add(artifact, "hashCode", GeneratedMemberKind.FUNCTION, "data-class synthesized hashCode")
    manifest.add(artifact, "toString", GeneratedMemberKind.FUNCTION, "data-class synthesized toString")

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
    for (i in 1..componentCount) {
        manifest.add(artifact, "component$i", GeneratedMemberKind.FUNCTION, "data-class synthesized component$i")
    }

    // Scalar field properties (excluding FK-backing columns,
    // which appear via the FK property).
    for (field in scalars) {
        manifest.add(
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
    for (fk in fks) {
        manifest.add(
            artifact,
            fk.propertyName,
            GeneratedMemberKind.PROPERTY,
            if (fk.isFieldBacked) "FK for field-backed edge '${fk.edgeApiName}'"
            else "FK for edge '${fk.edgeApiName}'",
        )
    }

    // Non-belongsTo edges (hasMany / hasOne / M2M) accessors live on
    // `${Entity}Edges`, not on the entity class, so they don't conflict
    // here — see addEdgesClassMembers for that artifact.
    @Suppress("UNUSED_PARAMETER") nonFkEdges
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
private fun addEdgesClassMembers(
    manifest: GeneratedMemberManifest,
    entityName: String,
    allEdges: List<entkt.schema.Edge>,
) {
    if (allEdges.isEmpty()) return
    val artifact = edgesArtifact(entityName)

    manifest.add(artifact, "copy", GeneratedMemberKind.FUNCTION, "data-class synthesized copy")
    manifest.add(artifact, "equals", GeneratedMemberKind.FUNCTION, "data-class synthesized equals")
    manifest.add(artifact, "hashCode", GeneratedMemberKind.FUNCTION, "data-class synthesized hashCode")
    manifest.add(artifact, "toString", GeneratedMemberKind.FUNCTION, "data-class synthesized toString")
    for (i in 1..allEdges.size) {
        manifest.add(artifact, "component$i", GeneratedMemberKind.FUNCTION, "data-class synthesized component$i")
    }

    for (edge in allEdges) {
        manifest.add(
            artifact,
            edge.apiName,
            GeneratedMemberKind.PROPERTY,
            "edge '${edge.apiName}'",
        )
    }
}

// ── Query class ──────────────────────────────────────────────────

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


/** Reserve names on both immutable query families and their shared mutable configuration scope. */
private fun addQueryClassMembers(
    manifest: GeneratedMemberManifest,
    entityName: String,
    allEdges: List<entkt.schema.Edge>,
) {
    val queries = listOf(queryArtifact(entityName), "${entityName}ReadQuery")
    val scope = "${entityName}QueryScope"
    manifest.add(queryArtifact(entityName), "forUpdate", GeneratedMemberKind.FUNCTION, "full-client locking read")
    for (query in queries) {
        for (fixed in FIXED_QUERY_PROPERTIES) {
            manifest.add(query, fixed, GeneratedMemberKind.PROPERTY, "fixed query member")
        }
        for (fixed in FIXED_QUERY_FUNCTIONS) {
            manifest.add(query, fixed, GeneratedMemberKind.FUNCTION, "fixed query member")
        }
    }
    for (fixed in listOf("client", "driver", "self")) {
        manifest.add(scope, fixed, GeneratedMemberKind.PROPERTY, "fixed query-scope member")
    }
    for (fixed in listOf("where", "orderBy", "limit", "offset", "combinedPredicate", "loadEdge", "buildForInternalUse")) {
        manifest.add(scope, fixed, GeneratedMemberKind.FUNCTION, "fixed query-scope member")
    }
    for (edge in allEdges) {
        val stem = edge.apiName.generatedStem()
        val identity = "edge declared '${edge.apiName}' (storage '${edge.name}')"
        for (query in queries) {
            manifest.add(query, "query$stem", GeneratedMemberKind.FUNCTION, "traversal for $identity")
        }
        manifest.add(scope, "load$stem", GeneratedMemberKind.FUNCTION, "edge load for $identity")
    }
}

// ── Entity companion ─────────────────────────────────────────────

private fun addEntityCompanionMembers(
    manifest: GeneratedMemberManifest,
    entityName: String,
    scalars: List<entkt.schema.Field>,
    fks: List<EdgeFk>,
    allEdges: List<entkt.schema.Edge>,
) {
    val artifact = companionArtifact(entityName)

    // Fixed companion members.
    manifest.add(artifact, "fromRow", GeneratedMemberKind.FUNCTION, "fixed entity companion decoder")
    manifest.add(artifact, "TABLE", GeneratedMemberKind.PROPERTY, "fixed entity companion TABLE")
    manifest.add(artifact, "SCHEMA", GeneratedMemberKind.PROPERTY, "fixed entity companion SCHEMA")

    // The id column ref — see EntityGenerator.buildIdColumnRef.
    // Always named exactly "id" since the id column is always the
    // schema's primary key.
    manifest.add(artifact, "id", GeneratedMemberKind.PROPERTY, "id column ref")

    // One column ref per scalar field (EntityGenerator.buildFieldColumnRef
    // uses field.apiName for the property name).
    for (field in scalars) {
        manifest.add(
            artifact,
            field.apiName,
            GeneratedMemberKind.PROPERTY,
            "column ref for field '${field.apiName}'",
        )
    }

    // One column ref per FK (EntityGenerator.buildEdgeColumnRef
    // uses fk.propertyName).
    for (fk in fks) {
        manifest.add(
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
    for (edge in allEdges) {
        manifest.add(
            artifact,
            edge.apiName,
            GeneratedMemberKind.PROPERTY,
            "edge ref for edge '${edge.apiName}'",
        )
    }
}

// ── Mutation interface (the shared writable surface) ─────────────

// ── Create draft ─────────────────────────────────────────────────

private fun addCreateDraftMembers(
    manifest: GeneratedMemberManifest,
    entityName: String,
    allScalars: List<entkt.schema.Field>,
    allFks: List<EdgeFk>,
) {
    val artifact = createDraftArtifact(entityName)
    manifest.add(
        artifact,
        "assignedFields",
        GeneratedMemberKind.PROPERTY,
        "create-draft assignment tracker",
    )
    manifest.add(
        artifact,
        "isSet",
        GeneratedMemberKind.FUNCTION,
        "create-draft assignment inspection",
    )

    // Create allows setting every scalar field (mutable + immutable)
    // and every FK (mutable + immutable). Immutability is a
    // "no UPDATE writes" rule, not a "no CREATE writes" rule.
    for (field in allScalars) {
        manifest.add(
            artifact,
            field.apiName,
            GeneratedMemberKind.MUTABLE_PROPERTY,
            "field '${field.apiName}' setter",
        )
    }
    for (fk in allFks) {
        manifest.add(
            artifact,
            fk.propertyName,
            GeneratedMemberKind.MUTABLE_PROPERTY,
            "FK setter for edge '${fk.edgeApiName}'",
        )
    }
}

// ── Update draft ─────────────────────────────────────────────────

private fun addUpdateDraftMembers(
    manifest: GeneratedMemberManifest,
    entityName: String,
    mutableScalars: List<entkt.schema.Field>,
    mutableFks: List<EdgeFk>,
    helperEligibleM2M: List<HelperEligibleM2M>,
) {
    val artifact = updateDraftArtifact(entityName)

    manifest.add(
        artifact,
        "dirtyFields",
        GeneratedMemberKind.PROPERTY,
        "fixed update-draft assignment tracker",
    )

    for (field in mutableScalars) {
        manifest.add(
            artifact,
            field.apiName,
            GeneratedMemberKind.MUTABLE_PROPERTY,
            "field '${field.apiName}' setter",
        )
    }
    for (fk in mutableFks) {
        manifest.add(
            artifact,
            fk.propertyName,
            GeneratedMemberKind.MUTABLE_PROPERTY,
            "FK setter for edge '${fk.edgeApiName}'",
        )
    }

    // Link-table M2M mutators live on the public update draft. Hook states
    // expose only the captured PendingEdgeOps snapshot.
    for (m2m in helperEligibleM2M) {
        manifest.add(
            artifact,
            m2m.mutatorPropertyName,
            GeneratedMemberKind.PROPERTY,
            "M2M edge mutator for edge '${m2m.mutatorPropertyName}'",
        )
    }

}

// ── Create mutation view ─────────────────────────────────────────

private fun addBeforeSaveStateMembers(
    manifest: GeneratedMemberManifest,
    entityName: String,
    mutableScalars: List<entkt.schema.Field>,
    mutableFks: List<EdgeFk>,
) {
    addStateAssignmentMembers(
        manifest,
        beforeSaveStateArtifact(entityName),
        mutableScalars,
        mutableFks,
    )
}

// ── Update mutation view ─────────────────────────────────────────

private fun addBeforeCreateStateMembers(
    manifest: GeneratedMemberManifest,
    entityName: String,
    scalars: List<entkt.schema.Field>,
    fks: List<EdgeFk>,
) {
    val artifact = beforeCreateStateArtifact(entityName)
    addStateContextMember(manifest, artifact, "client", "fixed hook-scoped client")
    addStateContextMember(manifest, artifact, "viewerContext", "fixed hook viewer context")
    addStateAssignmentMembers(manifest, artifact, scalars, fks)
}

private fun addBeforeUpdateStateMembers(
    manifest: GeneratedMemberManifest,
    entityName: String,
    mutableScalars: List<entkt.schema.Field>,
    mutableFks: List<EdgeFk>,
) {
    val artifact = beforeUpdateStateArtifact(entityName)
    addStateContextMember(manifest, artifact, "client", "fixed hook-scoped client")
    addStateContextMember(manifest, artifact, "viewerContext", "fixed hook viewer context")
    addStateContextMember(manifest, artifact, "before", "fixed pre-update entity")
    addStateContextMember(manifest, artifact, "pendingEdges", "fixed pending-edge snapshot")
    addStateAssignmentMembers(manifest, artifact, mutableScalars, mutableFks)
}

private fun addStateContextMember(
    manifest: GeneratedMemberManifest,
    artifact: String,
    name: String,
    source: String,
) {
    manifest.add(artifact, name, GeneratedMemberKind.PROPERTY, source)
}

private fun addStateAssignmentMembers(
    manifest: GeneratedMemberManifest,
    artifact: String,
    scalars: List<entkt.schema.Field>,
    fks: List<EdgeFk>,
) {
    if (scalars.isNotEmpty() || fks.isNotEmpty()) {
        manifest.add(artifact, "copy", GeneratedMemberKind.FUNCTION, "private hook-state copy helper")
    }
    for (field in scalars) {
        addStateAssignmentMembers(
            manifest,
            artifact,
            field.apiName,
            "field '${field.apiName}'",
        )
    }
    for (fk in fks) {
        addStateAssignmentMembers(
            manifest,
            artifact,
            fk.propertyName,
            "FK for edge '${fk.edgeApiName}'",
        )
    }
}

private fun addStateAssignmentMembers(
    manifest: GeneratedMemberManifest,
    artifact: String,
    propertyName: String,
    source: String,
) {
    manifest.add(artifact, propertyName, GeneratedMemberKind.PROPERTY, "$source patch")
    manifest.add(
        artifact,
        setMethodName(propertyName),
        GeneratedMemberKind.FUNCTION,
        "$source set transformation",
    )
    manifest.add(
        artifact,
        unsetMethodName(propertyName),
        GeneratedMemberKind.FUNCTION,
        "$source unset transformation",
    )
}
