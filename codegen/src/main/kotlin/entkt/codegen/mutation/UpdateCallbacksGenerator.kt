package entkt.codegen.mutation

import com.squareup.kotlinpoet.ClassName
import com.squareup.kotlinpoet.CodeBlock
import com.squareup.kotlinpoet.FileSpec
import com.squareup.kotlinpoet.FunSpec
import com.squareup.kotlinpoet.KModifier
import com.squareup.kotlinpoet.MemberName
import com.squareup.kotlinpoet.ParameterizedTypeName.Companion.parameterizedBy
import com.squareup.kotlinpoet.asClassName
import entkt.codegen.GeneratedClassNames
import entkt.codegen.apiName
import entkt.codegen.columnName
import entkt.codegen.kotlinpoet.classType
import entkt.codegen.kotlinpoet.codeBlock
import entkt.codegen.kotlinpoet.entktInternalFileOptIn
import entkt.codegen.kotlinpoet.function
import entkt.codegen.kotlinpoet.kotlinFile
import entkt.codegen.kotlinpoet.parameter
import entkt.codegen.kotlinpoet.primaryConstructor
import entkt.codegen.kotlinpoet.property
import entkt.codegen.kotlinpoet.statement
import entkt.codegen.metadata.EdgeForeignKey
import entkt.codegen.metadata.EntityGenerationSpec
import entkt.codegen.metadata.LinkTableEdge
import entkt.codegen.metadata.viewerContextType
import entkt.runtime.driver.IdStrategy
import entkt.schema.Field
import entkt.schema.FieldType
import entkt.schema.UpdateDefault

/**
 * Generates `${Entity}UpdateCallbacks`, the schema-specific steps the runtime calls during an update:
 * converting the draft into hook states, building the rule input, and writing relationship changes.
 * The runtime owns lifecycle sequencing.
 */
internal class UpdateCallbacksGenerator(
    private val packageName: String,
    private val viewer: ClassName,
) {
    companion object {
        private val DRIVER = ClassName("entkt.runtime.driver", "DatabaseDriver")
        private val COMPUTE_EDGE_CHANGES = MemberName("entkt.runtime.mutation", "computeEdgeChanges")
        private val PREDICATE = ClassName("entkt.query", "Predicate")
        private val OP_CLASS = ClassName("entkt.query", "Op")
        private val UPDATE_MUTATION_CALLBACKS =
            ClassName("entkt.runtime.mutation.execution", "UpdateMutationCallbacks")
        private val FIELD_PATCH = ClassName("entkt.runtime.mutation", "FieldPatch")
        private val FIELD_PATCH_OR_ELSE = MemberName("entkt.runtime.mutation", "orElse")
        private val RELATIONSHIP_LOCK_KEY = ClassName("entkt.runtime.mutation", "RelationshipLockKey")
        private val UUID_CLASS = ClassName("java.util", "UUID")
        private val UPDATE_MUTATION_REQUEST =
            ClassName("entkt.runtime.mutation", "UpdateMutationRequest")
        private val PREPARED_UPDATE =
            ClassName("entkt.runtime.mutation.execution", "PreparedUpdate")
        private val UPDATE_PREPARATION =
            ClassName("entkt.runtime.mutation.execution", "UpdatePreparation")
        private val UPDATE_PREPARATION_SCOPE =
            ClassName("entkt.runtime.mutation.execution", "UpdatePreparationScope")
        private val UPDATE_WRITE_TRACKER =
            ClassName("entkt.runtime.mutation.execution", "UpdateWriteTracker")
        private val UPDATE_RELATIONSHIP_REQUIREMENTS =
            ClassName("entkt.runtime.mutation.execution", "UpdateRelationshipRequirements")
    }

    private val classNames = GeneratedClassNames(packageName)
    private val viewerContext = viewerContextType(viewer)

    fun generateFileSpec(entitySpec: EntityGenerationSpec): FileSpec {
        val entityName = entitySpec.entityName
        val draftClass = classNames.updateDraft(entityName)
        val allFields = entitySpec.nonForeignKeyFields
        val mutableFields = allFields.filter { !it.immutable }
        // Immutable FKs are create-only — the hook-facing view and the patch
        // must not expose a write path for them.
        val allEdgeForeignKeys = entitySpec.edgeForeignKeys
        val edgeForeignKeys = allEdgeForeignKeys.filter { !it.immutable }

        val entityClass = classNames.entity(entityName)
        val callbacksClass = classNames.updateCallbacks(entityName)
        val beforeSaveStateClass = classNames.beforeSaveState(entityName)
        val beforeUpdateStateClass = classNames.beforeUpdateState(entityName)
        val ruleInputClass = classNames.updateRuleInput(entityName)
        val clientScopeClass = classNames.entClientScope

        val linkTableEdges = entitySpec.linkTableEdges

        val pendingEdgeOpsClass = classNames.pendingEdgeOps(entityName)
        val callbacksType = classType(callbacksClass.simpleName) {
            addModifiers(KModifier.INTERNAL)
            addSuperinterface(
                UPDATE_MUTATION_CALLBACKS.parameterizedBy(
                    viewer,
                    draftClass,
                    entityClass,
                    pendingEdgeOpsClass,
                    beforeSaveStateClass,
                    beforeUpdateStateClass,
                    ruleInputClass,
                ),
            )
            primaryConstructor {
                parameter("driver", DRIVER)
                parameter("client", clientScopeClass)
            }
            property("driver", DRIVER) {
                addModifiers(KModifier.PRIVATE)
                initializer("driver")
            }
            property("client", clientScopeClass) {
                addModifiers(KModifier.PRIVATE)
                initializer("client")
            }
            function("toBeforeSaveState", beforeSaveStateClass) {
                addModifiers(KModifier.OVERRIDE)
                parameter("draft", draftClass)
                statement("return draft._buildBeforeSaveState()")
            }
            addFunction(buildToBeforeUpdateStateFunction(entityName, mutableFields, edgeForeignKeys))
            addFunction(buildBuildEdgeChangesFunction(entityName, linkTableEdges))
            if (linkTableEdges.isNotEmpty()) {
                addFunction(buildRelationshipRequirementsFunction(entitySpec))
            }
            addFunction(buildCapturePendingEdgesFunction(entitySpec))
            addFunction(buildRequestedPatchFunction(entitySpec))
            addFunction(buildBuildRuleInputFunction(entitySpec))
            addFunction(buildRelationshipFunction(entitySpec))
        }

        return kotlinFile(packageName, callbacksClass.simpleName) {
            addAnnotation(entktInternalFileOptIn())
            addType(callbacksType)
        }
    }

    private fun buildToBeforeUpdateStateFunction(
        entityName: String,
        mutableFields: List<Field>,
        edgeForeignKeys: List<EdgeForeignKey>,
    ): FunSpec {
        val beforeUpdateStateClass = classNames.beforeUpdateState(entityName)
        return function("toBeforeUpdateState", beforeUpdateStateClass) {
            addModifiers(KModifier.OVERRIDE)
            parameter("viewerContext", viewerContext)
            parameter("before", classNames.entity(entityName))
            parameter("pendingEdges", classNames.pendingEdgeOps(entityName))
            parameter("beforeSaveState", classNames.beforeSaveState(entityName))
            addCode(codeBlock {
                add("return %T(\n", beforeUpdateStateClass)
                indent()
                add("client = client,\n")
                add("viewerContext = viewerContext,\n")
                add("before = before,\n")
                add("pendingEdges = pendingEdges,\n")
                mutableFields.forEach { field ->
                    add("%L = beforeSaveState.%L,\n", field.apiName, field.apiName)
                }
                edgeForeignKeys.forEach { foreignKey ->
                    add("%L = beforeSaveState.%L,\n", foreignKey.propertyName, foreignKey.propertyName)
                }
                unindent()
                add(")\n")
            })
        }
    }

    /**
     * Build `_buildEdgeChanges()`, the private method
     * that reads current junction rows for each link-table edge
     * with pending ops and computes the per-entity `${Schema}EdgeChangesView`
     * sidecar surfaced through update privacy and validation items.
     *
     * Per-edge logic:
     *  - When the edge has no pending ops, skip the junction read and
     *    emit an empty `EdgeChanges()` so the database round-trip is
     *    only paid for edges the caller actually touched.
     *  - When the edge has pending ops, read the junction table for
     *    rows whose source FK matches the owner id, deduplicate the
     *    target ids into a set, and delegate to
     *    [entkt.runtime.mutation.computeEdgeChanges] for the actual added /
     *    removed delta.
     *
     * For schemas with zero link-table M2M edges the function just
     * returns `${Schema}EdgeChangesView()` (no junction work).
     */
    private fun buildBuildEdgeChangesFunction(
        entityName: String,
        linkTableEdges: List<LinkTableEdge>,
    ): FunSpec {
        val edgeChangesViewClass = classNames.edgeChangesView(entityName)
        val pendingEdgeOpsClass = classNames.pendingEdgeOps(entityName)
        if (linkTableEdges.isEmpty()) {
            return function("_buildEdgeChanges", edgeChangesViewClass) {
                addModifiers(KModifier.PRIVATE)
                parameter("id", Any::class.asClassName())
                parameter("pendingEdges", pendingEdgeOpsClass)
                statement("return %T()", edgeChangesViewClass)
            }
        }

        val body = codeBlock {
            for (edge in linkTableEdges) {
                val prop = edge.mutatorPropertyName
                val currentVar = "_current_${prop}"
                val targetIdType = edge.targetIdTypeName
                // Read current junction state only when the edge has pending ops.
                // Junction-table query: predicate has no entity scope.
                // Predicate.Leaf<Any> renders the same structural data
                // (field/op/value) and erases at the driver boundary.
                add(
                    "val %L: Set<%T> = if (pendingEdges.%L.hasChanges) {\n" +
                        "  driver.query(%S, listOf(%T.Leaf<%T>(%S, %T.EQ, id)), emptyList(), null, null)\n" +
                        "    .map { it[%S] as %T }\n" +
                        "    .toSet()\n" +
                        "} else emptySet()\n",
                    currentVar, targetIdType, prop,
                    edge.junctionTable, PREDICATE, Any::class.asClassName(), edge.junctionSourceColumn, OP_CLASS,
                    edge.junctionTargetColumn, targetIdType,
                )
            }
            add("return %T(\n", edgeChangesViewClass)
            for (edge in linkTableEdges) {
                val prop = edge.mutatorPropertyName
                val currentVar = "_current_${prop}"
                add(
                    "  %L = %M(pendingEdges.%L, %L),\n",
                    prop, COMPUTE_EDGE_CHANGES, prop, currentVar,
                )
            }
            add(")\n")
        }
        return function("_buildEdgeChanges", edgeChangesViewClass) {
            addModifiers(KModifier.PRIVATE)
            parameter("id", Any::class.asClassName())
            parameter("pendingEdges", pendingEdgeOpsClass)
            addCode(body)
        }
    }

    private fun buildRelationshipRequirementsFunction(entitySpec: EntityGenerationSpec): FunSpec {
        val entityName = entitySpec.entityName
        val draftClass = classNames.updateDraft(entityName)

        return function(
            "relationshipRequirements",
            UPDATE_RELATIONSHIP_REQUIREMENTS,
        ) {
            addModifiers(KModifier.OVERRIDE)
            parameter("draft", draftClass)
            statement("val canonicalLockKeys = mutableListOf<%T>()", RELATIONSHIP_LOCK_KEY)
            addCode(
                buildCanonicalRelationshipLockKeysStatements(
                    entitySpec,
                    receiver = "draft",
                    destination = "canonicalLockKeys",
                ),
            )
            addCode(codeBlock {
                add("return %T(\n", UPDATE_RELATIONSHIP_REQUIREMENTS)
                indent()
                add("hasPendingWrites = draft._hasPendingLinkTableM2MOps(),\n")
                add("requiresInsertIgnore = draft._hasPendingLinkTableM2MInserts(),\n")
                add("canonicalLockKeys = canonicalLockKeys,\n")
                unindent()
                add(")\n")
            })
        }
    }

    private fun buildCapturePendingEdgesFunction(entitySpec: EntityGenerationSpec): FunSpec {
        val entityName = entitySpec.entityName
        val draftClass = classNames.updateDraft(entityName)
        val pendingEdgesClass = classNames.pendingEdgeOps(entityName)

        return function(
            "capturePendingEdges",
            pendingEdgesClass,
        ) {
            addModifiers(KModifier.OVERRIDE)
            parameter("draft", draftClass)
            statement("return draft._buildPendingEdgeOps()")
        }
    }

    /** Lower the final hook state into the canonical typed update patch. */
    private fun buildRequestedPatchFunction(entitySpec: EntityGenerationSpec): FunSpec {
        val entityName = entitySpec.entityName
        val patchClass = classNames.updatePatch(entityName)
        val beforeUpdateStateClass = classNames.beforeUpdateState(entityName)
        val mutableFields = entitySpec.nonForeignKeyFields.filterNot { it.immutable }
        val edgeForeignKeys = entitySpec.edgeForeignKeys.filterNot { it.immutable }

        return function(
            "buildRequestedPatch",
            patchClass,
        ) {
            addModifiers(KModifier.PRIVATE)
            parameter("state", beforeUpdateStateClass)
            addCode(codeBlock {
                add("val patch = %T(\n", patchClass)
                indent()
                mutableFields.forEach { field ->
                    add("%L = state.%L,\n", field.apiName, field.apiName)
                }
                edgeForeignKeys.forEach { foreignKey ->
                    add("%L = state.%L,\n", foreignKey.propertyName, foreignKey.propertyName)
                }
                unindent()
                add(")\n")
            })
            statement(
                "return %L",
                buildLifecyclePatchSnapshot(entitySpec, "patch"),
            )
        }
    }

    /**
     * Detach caller-owned JSON `FieldPatch.Set` entries at UPDATE preparation,
     * not per rule, while preserving `Unset` and
     * explicit `Set(null)`. Immutable fields are absent from generated patches.
     */
    private fun buildLifecyclePatchSnapshot(entitySpec: EntityGenerationSpec, source: String): CodeBlock {
        val entityName = entitySpec.entityName
        val entityClass = classNames.entity(entityName)
        val mutableFields = entitySpec.nonForeignKeyFields.filterNot { it.immutable }

        val mutableJsonFields = mutableFields.filter { it.type == FieldType.JSON }
        if (mutableJsonFields.isEmpty()) {
            return CodeBlock.of("%L", source)
        }
        return codeBlock {
            add("%L.copy(\n", source)
            for (field in mutableJsonFields) {
                val property = field.apiName
                add("  %L = when (val entry = %L.%L) {\n", property, source, property)
                add(
                    "    is %T.Set -> %T.Set(driver.copyJsonValue(%T.TABLE, %S, entry.value))\n",
                    FIELD_PATCH,
                    FIELD_PATCH,
                    entityClass,
                    field.columnName,
                )
                add("    %T.Unset -> %T.Unset\n", FIELD_PATCH, FIELD_PATCH)
                add("  },\n")
            }
            add(")")
        }
    }

    private fun buildBuildRuleInputFunction(entitySpec: EntityGenerationSpec): FunSpec {
        val entityName = entitySpec.entityName
        val entityClass = classNames.entity(entityName)
        val draftClass = classNames.updateDraft(entityName)
        val pendingEdgesClass = classNames.pendingEdgeOps(entityName)
        val beforeUpdateStateClass = classNames.beforeUpdateState(entityName)
        val ruleInputClass = classNames.updateRuleInput(entityName)
        val mutableFields = entitySpec.nonForeignKeyFields.filterNot { it.immutable }
        val edgeForeignKeys = entitySpec.edgeForeignKeys.filterNot { it.immutable }
        val linkTableEdges = entitySpec.linkTableEdges

        return function(
            "buildRuleInput",
            UPDATE_PREPARATION.parameterizedBy(ruleInputClass),
        ) {
            addModifiers(KModifier.OVERRIDE)
            parameter("request", UPDATE_MUTATION_REQUEST.parameterizedBy(draftClass))
            parameter("before", entityClass)
            parameter("pendingEdges", pendingEdgesClass)
            parameter("hookState", beforeUpdateStateClass)
            parameter("scope", UPDATE_PREPARATION_SCOPE)
            statement("val requestedPatch = buildRequestedPatch(hookState)")
            val hasAssignments = codeBlock {
                val properties = buildList {
                    mutableFields.forEach { add(it.apiName) }
                    edgeForeignKeys.forEach { add(it.propertyName) }
                }
                if (properties.isEmpty()) {
                    add("false")
                } else {
                    properties.forEachIndexed { index, property ->
                        if (index > 0) add(" || ")
                        add("(requestedPatch.%L is %T.Set)", property, FIELD_PATCH)
                    }
                }
            }
            statement("val hasFieldAssignments = %L", hasAssignments)
            if (linkTableEdges.isNotEmpty()) {
                statement("val edgeChanges = scope.driverRead { _buildEdgeChanges(request.id, pendingEdges) }")
            } else {
                statement("val edgeChanges = _buildEdgeChanges(request.id, pendingEdges)")
            }

            val emptyCondition = if (linkTableEdges.isEmpty()) {
                "!hasFieldAssignments"
            } else {
                "!hasFieldAssignments && !request.draft._hasPendingLinkTableM2MOps()"
            }
            beginControlFlow("if ($emptyCondition)")
            statement("val effectivePatch = requestedPatch")
            addCode(buildCandidateConstructionStatement(entitySpec))
            addCode(buildPreparedReturnStatement(entitySpec, isNoOp = true))
            endControlFlow()

            addCode(buildEffectivePatchConstructionStatement(entitySpec))
            statement("val values = mutableMapOf<String, Any?>()")
            addCode(buildOwnerValuesStatements(entitySpec))
            addCode(buildCandidateConstructionStatement(entitySpec))
            addCode(buildPreparedReturnStatement(entitySpec, isNoOp = false))
        }
    }

    private fun buildPreparedReturnStatement(entitySpec: EntityGenerationSpec, isNoOp: Boolean): CodeBlock {
        val entityName = entitySpec.entityName
        val ruleInputClass = classNames.updateRuleInput(entityName)

        return codeBlock {
            add("return %T.Ready(\n", UPDATE_PREPARATION)
            indent()
            add("%T(\n", PREPARED_UPDATE)
            indent()
            add("state = %T(\n", ruleInputClass)
            indent()
            add("before = before,\n")
            add("requestedPatch = requestedPatch,\n")
            add("effectivePatch = effectivePatch,\n")
            add("candidate = candidate,\n")
            add("edgeChanges = edgeChanges,\n")
            unindent()
            add("),\n")
            if (isNoOp) {
                add("values = emptyMap(),\n")
            } else {
                add("values = values,\n")
            }
            add("isNoOp = %L,\n", isNoOp)
            unindent()
            add("),\n")
            unindent()
            add(")\n")
        }
    }

    private fun buildOwnerValuesStatements(entitySpec: EntityGenerationSpec): CodeBlock {
        val mutableFields = entitySpec.nonForeignKeyFields.filterNot { it.immutable }
        val edgeForeignKeys = entitySpec.edgeForeignKeys.filterNot { it.immutable }

        val builder = CodeBlock.builder()

        for (field in mutableFields) {
            val property = field.apiName
            val column = field.columnName
            when {
                field.type == FieldType.ENUM && field.nullable -> builder.add(
                    "(effectivePatch.%L as? %T.Set)?.let { values[%S]·=·it.value?.name }\n",
                    property,
                    FIELD_PATCH,
                    column,
                )
                field.type == FieldType.ENUM -> builder.add(
                    "(effectivePatch.%L as? %T.Set)?.let { values[%S]·=·it.value.name }\n",
                    property,
                    FIELD_PATCH,
                    column,
                )
                field.type == FieldType.PGVECTOR -> {
                    val dimensions = (field.storage as? entkt.schema.ColumnStorage.Native)?.dimensions
                        ?: error("pgvector field '${field.apiName}' missing dimensions metadata")
                    val nullableAccess = if (field.nullable) "?" else ""
                    builder.add(
                        "(effectivePatch.%L as? %T.Set)?.let { values[%S]·=·" +
                            "it.value$nullableAccess.also { vec -> require(vec.dimensions == %L) { %S } } }\n",
                        property,
                        FIELD_PATCH,
                        column,
                        dimensions,
                        "${field.apiName} expects vector($dimensions)",
                    )
                }
                else -> builder.add(
                    "(effectivePatch.%L as? %T.Set)?.let { values[%S]·=·it.value }\n",
                    property,
                    FIELD_PATCH,
                    column,
                )
            }
        }
        for (foreignKey in edgeForeignKeys) {
            builder.add(
                "(effectivePatch.%L as? %T.Set)?.let { values[%S]·=·it.value }\n",
                foreignKey.propertyName,
                FIELD_PATCH,
                foreignKey.columnName,
            )
        }

        return builder.build()
    }

    private fun buildRelationshipFunction(entitySpec: EntityGenerationSpec): FunSpec {
        val entityName = entitySpec.entityName
        val draftClass = classNames.updateDraft(entityName)
        val ruleInputClass = classNames.updateRuleInput(entityName)
        val linkTableEdges = entitySpec.linkTableEdges

        return function("persistRelationships") {
            addModifiers(KModifier.OVERRIDE)
            parameter("request", UPDATE_MUTATION_REQUEST.parameterizedBy(draftClass))
            parameter("state", ruleInputClass)
            parameter("writes", UPDATE_WRITE_TRACKER)
            if (linkTableEdges.isEmpty()) return@function

            statement("val edgeChanges = state.edgeChanges")
            for (edge in linkTableEdges) {
                val property = edge.mutatorPropertyName
                beginControlFlow("if (edgeChanges.%L.added.isNotEmpty())", property)
                beginControlFlow("for (_targetId in edgeChanges.%L.added)", property)
                when (edge.junctionIdStrategy) {
                    IdStrategy.CLIENT_UUID -> statement(
                        "if (driver.insertIgnore(%S, " +
                            "mapOf(%S to %T.randomUUID(), %S to request.id, %S to _targetId), " +
                            "conflictColumns = listOf(%S, %S)) != null) writes.markWritten()",
                        edge.junctionTable,
                        "id",
                        UUID_CLASS,
                        edge.junctionSourceColumn,
                        edge.junctionTargetColumn,
                        edge.junctionSourceColumn,
                        edge.junctionTargetColumn,
                    )
                    IdStrategy.AUTO_INT, IdStrategy.AUTO_LONG -> statement(
                        "if (driver.insertIgnore(%S, mapOf(%S to request.id, %S to _targetId), " +
                            "conflictColumns = listOf(%S, %S)) != null) writes.markWritten()",
                        edge.junctionTable,
                        edge.junctionSourceColumn,
                        edge.junctionTargetColumn,
                        edge.junctionSourceColumn,
                        edge.junctionTargetColumn,
                    )
                    IdStrategy.EXPLICIT -> error(
                        "Unexpected junction id strategy '${edge.junctionIdStrategy}' for " +
                            "M2M edge '${edge.edgeName}'",
                    )
                }
                endControlFlow()
                endControlFlow()
                beginControlFlow("if (edgeChanges.%L.removed.isNotEmpty())", property)
                statement(
                    "if (driver.deleteMany(%S, listOf(%T.Leaf<%T>(%S, %T.EQ, request.id), " +
                        "%T.Leaf<%T>(%S, %T.IN, edgeChanges.%L.removed.toList()))) > 0) writes.markWritten()",
                    edge.junctionTable,
                    PREDICATE,
                    Any::class.asClassName(),
                    edge.junctionSourceColumn,
                    OP_CLASS,
                    PREDICATE,
                    Any::class.asClassName(),
                    edge.junctionTargetColumn,
                    OP_CLASS,
                    property,
                )
                endControlFlow()
            }
        }
    }

    private fun buildCanonicalRelationshipLockKeysStatements(
        entitySpec: EntityGenerationSpec,
        receiver: String,
        destination: String,
    ): CodeBlock {
        val linkTableEdges = entitySpec.linkTableEdges

        val groups = linkTableEdges.groupBy { edge ->
            edge.junctionTable to listOf(edge.junctionSourceColumn, edge.junctionTargetColumn).sorted()
        }
        val orderedKeys = groups.keys.sortedWith(compareBy({ it.first }, { it.second.joinToString(",") }))
        val builder = CodeBlock.builder()

        for (key in orderedKeys) {
            val edges = groups.getValue(key)
            val guard = edges.joinToString(" || ") { "$receiver.${it.mutatorPropertyName}.hasOps()" }
            builder.beginControlFlow("if (%L)", guard)
            builder.addStatement(
                "%L += %T.canonical(%S, listOf(%S, %S))",
                destination,
                RELATIONSHIP_LOCK_KEY,
                key.first,
                key.second[0],
                key.second[1],
            )
            builder.endControlFlow()
        }

        return builder.build()
    }

    private fun buildEffectivePatchConstructionStatement(entitySpec: EntityGenerationSpec): CodeBlock {
        val entityName = entitySpec.entityName
        val patchClass = classNames.updatePatch(entityName)
        val mutableFields = entitySpec.nonForeignKeyFields.filterNot { it.immutable }
        val edgeForeignKeys = entitySpec.edgeForeignKeys.filterNot { it.immutable }

        if (mutableFields.none { it.updateDefault != null }) {
            return codeBlock {
                statement("val effectivePatch = requestedPatch")
            }
        }
        return codeBlock {
            add("val effectivePatch = %T(\n", patchClass)
            for (field in mutableFields) {
                val property = field.apiName
                if (field.updateDefault == null) {
                    add("  %L = requestedPatch.%L,\n", property, property)
                } else {
                    add(
                        "  %L = if (requestedPatch.%L is %T.Set) requestedPatch.%L else %T.Set(%L),\n",
                        property,
                        property,
                        FIELD_PATCH,
                        property,
                        FIELD_PATCH,
                        updateDefaultCodeBlock(field),
                    )
                }
            }
            edgeForeignKeys.forEach { foreignKey ->
                add("  %L = requestedPatch.%L,\n", foreignKey.propertyName, foreignKey.propertyName)
            }
            add(")\n")
        }
    }

    private fun buildCandidateConstructionStatement(entitySpec: EntityGenerationSpec): CodeBlock {
        val entityName = entitySpec.entityName
        val candidateClass = classNames.writeCandidate(entityName)
        val allFields = entitySpec.nonForeignKeyFields
        val allEdgeForeignKeys = entitySpec.edgeForeignKeys

        return codeBlock {
            add("val candidate = %T(\n", candidateClass)
            for (field in allFields) {
                val property = field.apiName
                if (field.immutable) {
                    add("  %L = before.%L,\n", property, property)
                } else {
                    add(
                        "  %L = effectivePatch.%L.%M(before.%L),\n",
                        property,
                        property,
                        FIELD_PATCH_OR_ELSE,
                        property,
                    )
                }
            }
            for (foreignKey in allEdgeForeignKeys) {
                if (foreignKey.immutable) {
                    add("  %L = before.%L,\n", foreignKey.propertyName, foreignKey.propertyName)
                } else {
                    add(
                        "  %L = effectivePatch.%L.%M(before.%L),\n",
                        foreignKey.propertyName,
                        foreignKey.propertyName,
                        FIELD_PATCH_OR_ELSE,
                        foreignKey.propertyName,
                    )
                }
            }
            add(")\n")
        }
    }

    private fun updateDefaultCodeBlock(field: Field): CodeBlock = when (field.updateDefault!!) {
        is UpdateDefault.Now -> {
            require(field.type == FieldType.INSTANT) {
                "Field '${field.apiName}' has UpdateDefault.Now but type is ${field.type}"
            }
            CodeBlock.of("%T.now()", ClassName("java.time", "Instant"))
        }
    }
}
