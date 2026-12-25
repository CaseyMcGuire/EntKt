package entkt.codegen.mutation

import com.squareup.kotlinpoet.BOOLEAN
import com.squareup.kotlinpoet.ClassName
import com.squareup.kotlinpoet.CodeBlock
import com.squareup.kotlinpoet.FunSpec
import com.squareup.kotlinpoet.KModifier
import com.squareup.kotlinpoet.MemberName
import com.squareup.kotlinpoet.ParameterizedTypeName.Companion.parameterizedBy
import com.squareup.kotlinpoet.asClassName
import entkt.codegen.GeneratedClassNames
import entkt.codegen.apiName
import entkt.codegen.columnName
import entkt.codegen.kotlinpoet.codeBlock
import entkt.codegen.kotlinpoet.function
import entkt.codegen.kotlinpoet.parameter
import entkt.codegen.kotlinpoet.statement
import entkt.codegen.metadata.EdgeForeignKey
import entkt.codegen.metadata.LinkTableEdge
import entkt.codegen.metadata.VIEWER_CONTEXT
import entkt.runtime.driver.IdStrategy
import entkt.schema.Field
import entkt.schema.FieldType
import entkt.schema.UpdateDefault

/** Emits the schema-specific UPDATE callback functions; runtime owns lifecycle sequencing. */
internal class UpdateSaveEmitter(
    private val packageName: String,
    private val entityName: String,
    private val allFields: List<Field>,
    private val edgeForeignKeys: List<EdgeForeignKey>,
    private val allEdgeForeignKeys: List<EdgeForeignKey>,
    private val linkTableEdges: List<LinkTableEdge>,
) {
    companion object {
        private val FIELD_PATCH = ClassName("entkt.runtime.mutation", "FieldPatch")
        private val FIELD_PATCH_OR_ELSE = MemberName("entkt.runtime.mutation", "orElse")
        private val RELATIONSHIP_LOCK_KEY = ClassName("entkt.runtime.mutation", "RelationshipLockKey")
        private val PREDICATE = ClassName("entkt.query", "Predicate")
        private val OP_CLASS = ClassName("entkt.query", "Op")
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
    private val entityClass = classNames.entity(entityName)
    private val patchClass = classNames.updatePatch(entityName)
    private val draftClass = classNames.updateDraft(entityName)
    private val pendingEdgesClass = classNames.pendingEdgeOps(entityName)
    private val beforeUpdateStateClass = classNames.beforeUpdateState(entityName)
    private val candidateClass = classNames.writeCandidate(entityName)
    private val ruleInputClass = classNames.updateRuleInput(entityName)
    private val mutableFields = allFields.filterNot { it.immutable }

    fun build(): List<FunSpec> = buildList {
        if (linkTableEdges.isNotEmpty()) {
            add(buildRelationshipRequirementsFunction())
        }
        add(buildCapturePendingEdgesFunction())
        add(buildRequestedPatchFunction())
        add(buildBuildRuleInputFunction())
        add(buildRelationshipFunction())
    }

    private fun buildRelationshipRequirementsFunction(): FunSpec = function(
        "relationshipRequirements",
        UPDATE_RELATIONSHIP_REQUIREMENTS,
    ) {
        addModifiers(KModifier.OVERRIDE)
        parameter("draft", draftClass)
        statement("val canonicalLockKeys = mutableListOf<%T>()", RELATIONSHIP_LOCK_KEY)
        addCode(buildCanonicalRelationshipLockKeysStatements(receiver = "draft", destination = "canonicalLockKeys"))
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

    private fun buildCapturePendingEdgesFunction(): FunSpec = function(
        "capturePendingEdges",
        pendingEdgesClass,
    ) {
        addModifiers(KModifier.OVERRIDE)
        parameter("draft", draftClass)
        statement("return draft._buildPendingEdgeOps()")
    }

    /** Lower the final hook state into the canonical typed update patch. */
    private fun buildRequestedPatchFunction(): FunSpec = function(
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
            buildLifecyclePatchSnapshot("patch"),
        )
    }

    /**
     * Detach caller-owned JSON `FieldPatch.Set` entries at UPDATE preparation,
     * not per rule, while preserving `Unset` and
     * explicit `Set(null)`. Immutable fields are absent from generated patches.
     */
    private fun buildLifecyclePatchSnapshot(source: String): CodeBlock {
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

    private fun buildBuildRuleInputFunction(): FunSpec = function(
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
        addCode(buildCandidateConstructionStatement())
        addCode(buildPreparedReturnStatement(isNoOp = true))
        endControlFlow()

        addCode(buildEffectivePatchConstructionStatement())
        statement("val values = mutableMapOf<String, Any?>()")
        addCode(buildOwnerValuesStatements())
        addCode(buildCandidateConstructionStatement())
        addCode(buildPreparedReturnStatement(isNoOp = false))
    }

    private fun buildPreparedReturnStatement(isNoOp: Boolean): CodeBlock {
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

    private fun buildOwnerValuesStatements(): CodeBlock {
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

    private fun buildRelationshipFunction(): FunSpec = function("persistRelationships") {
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
                    "if (driver.insertIgnore(%S, mapOf(%S to %T.randomUUID(), %S to request.id, %S to _targetId), " +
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

    private fun buildCanonicalRelationshipLockKeysStatements(receiver: String, destination: String): CodeBlock {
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

    private fun buildEffectivePatchConstructionStatement(): CodeBlock {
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

    private fun buildCandidateConstructionStatement(): CodeBlock {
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
