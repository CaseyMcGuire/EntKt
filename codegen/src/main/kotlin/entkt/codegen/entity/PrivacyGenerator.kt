package entkt.codegen.entity

import entkt.codegen.apiName
import com.squareup.kotlinpoet.AnnotationSpec
import com.squareup.kotlinpoet.ClassName
import com.squareup.kotlinpoet.FileSpec
import com.squareup.kotlinpoet.FunSpec
import com.squareup.kotlinpoet.KModifier
import com.squareup.kotlinpoet.ParameterizedTypeName.Companion.parameterizedBy
import com.squareup.kotlinpoet.PropertySpec
import com.squareup.kotlinpoet.TypeName
import com.squareup.kotlinpoet.TypeSpec
import com.squareup.kotlinpoet.UNIT
import entkt.codegen.entityName
import entkt.codegen.metadata.EdgeFk
import entkt.codegen.kotlinpoet.classType
import entkt.codegen.kotlinpoet.function
import entkt.codegen.kotlinpoet.kotlinFile
import entkt.codegen.kotlinpoet.parameter
import entkt.codegen.kotlinpoet.primaryConstructor
import entkt.codegen.kotlinpoet.property
import entkt.codegen.kotlinpoet.statement
import entkt.codegen.metadata.HelperEligibleM2M
import entkt.codegen.metadata.computeEdgeFks
import entkt.codegen.metadata.entityPrivacyConfigType
import entkt.codegen.metadata.entityValidationConfigType
import entkt.codegen.metadata.helperEligibleM2MEdges
import entkt.codegen.metadata.resolvedTypeName
import entkt.codegen.metadata.scalarFields
import entkt.codegen.metadata.toTypeName
import entkt.codegen.mutation.RULE_INPUT_KDOC
import entkt.schema.EntSchema
import entkt.schema.Field
import kotlin.reflect.jvm.jvmErasure

private val ENTITY_POLICY = ClassName("entkt.runtime.privacy", "EntityPolicy")
private val ENTITY_PRIVACY_SCOPE = ClassName("entkt.runtime.privacy", "EntityPrivacyScope")
private val FIELD_PATCH = ClassName("entkt.runtime.mutation", "FieldPatch")
private val WRITE_CANDIDATE = ClassName("entkt.runtime.mutation", "WriteCandidate")
private val PENDING_EDGE_OPS = ClassName("entkt.runtime.mutation", "PendingEdgeOps")
private val UPDATE_PENDING_EDGES =
    ClassName("entkt.runtime.mutation", "UpdatePendingEdges")
private val EDGE_CHANGES = ClassName("entkt.runtime.mutation", "EdgeChanges")

/**
 * Emits per-entity privacy infrastructure:
 *
 * - `{Entity}PrivacyScope` — binds the runtime registration DSL to the viewer type, the client, and the lifecycle item types
 * - `{Entity}PolicyScope` — outer scope passed to [EntityPolicy.configure]
 * - `{Entity}WriteCandidate` — snapshot of writable fields for write rules
 *
 * CREATE, UPDATE, and DELETE rules share the lifecycle inputs emitted by
 * `LifecycleRuleInputGenerator` with validation rules.
 */
internal class PrivacyGenerator(
    private val packageName: String,
    private val viewer: ClassName,
) {

    fun generate(schema: EntSchema): FileSpec {
        val entityName = schema.entityName
        val entityClass = ClassName(packageName, entityName)
        // Privacy rule contexts get the stable read-only client plus the caller's explicit
        // viewerContext — rule writes are compile errors, and nested rule reads
        // pass that context to their terminals. The concrete type makes the
        // viewer-scoped read posture visible in helper signatures.
        val readClientClass = ClassName(packageName, "ReadOnlyEntClient")
        val configType = entityPrivacyConfigType(packageName, entityName, viewer)
        val privacyScopeClass = ClassName(packageName, "${entityName}PrivacyScope")
        val policyScopeClass = ClassName(packageName, "${entityName}PolicyScope")
        val candidateClass = ClassName(packageName, "${entityName}WriteCandidate")
        val patchClass = ClassName(packageName, "${entityName}UpdatePatch")
        val pendingEdgeOpsClass = ClassName(packageName, "${entityName}PendingEdgeOps")
        val edgeChangesViewClass = ClassName(packageName, "${entityName}EdgeChangesView")

        // Backing FK columns flow through `edgeFks` for write candidates
        // and update patches so their type/nullability come from the
        // relationship, not the scalar field declaration.
        val fields = scalarFields(schema)
        val edgeFks = computeEdgeFks(schema)
        val sensitivePropertyNames = findSensitivePropertyNames(fields, edgeFks)
        // Kotlin's data-class toString displays JVM arrays by content.
        val arrayPropertyNames = fields.filter { it.jsonType?.jvmErasure?.java?.isArray == true }
            .mapTo(mutableSetOf()) { it.apiName }

        // Helper-eligible link-table M2M edges. Each
        // contributes a typed `PendingEdgeOps<ID>` field on the per-entity
        // aggregator surfaced through the before-update hook state. Empty
        // list → empty aggregator (uniform hook-state shape across entities).
        val helperEligibleEdges = helperEligibleM2MEdges(schema)

        // Operation input class names. The runtime PrivacyRuleContext holds
        // privacy/client state once for the whole evaluation phase.
        val updateInput = ClassName(packageName, "${entityName}UpdateRuleInput")
        val deleteInput = ClassName(packageName, "${entityName}DeleteRuleInput")

        return kotlinFile(packageName, "${entityName}Privacy") {
            addType(
                buildWriteCandidate(candidateClass, entityClass, fields, edgeFks)
                    .withRedactedToString(sensitivePropertyNames, arrayPropertyNames),
            )
            addType(
                buildUpdatePatch(patchClass, fields, edgeFks)
                    .withRedactedToString(sensitivePropertyNames),
            )

        // PendingEdgeOps aggregator. One typed
        // `PendingEdgeOps<TargetIdType>` per helper-eligible M2M edge,
        // exposed read-only on the before-update hook state. Schemas without
        // helper-eligible M2M edges still
        // get a type — a no-fields class — so hook authors can write
        // `ctx.pendingEdges` without entity-conditional types.
            addType(
                buildPendingEdgeOpsAggregator(
                    pendingEdgeOpsClass,
                    entityClass,
                    helperEligibleEdges,
                ),
            )

        // EdgeChangesView aggregator.
        // One typed `EdgeChanges<TargetIdType>` per helper-eligible M2M
        // edge — the privacy/validation sidecar that surfaces both
        // caller intent and computed database delta. Same empty-class
        // fallback for schemas without helper-eligible edges so the
        // privacy/validation item shape is uniform.
            addType(buildEdgeChangesViewAggregator(edgeChangesViewClass, helperEligibleEdges))

        // PrivacyScope
            addType(
            buildPrivacyScope(
                privacyScopeClass,
                configType,
                readClientClass,
                entityClass,
                candidateClass,
                updateInput,
                deleteInput,
            ),
            )

        // PolicyScope
            addType(buildPolicyScope(entityName, policyScopeClass, privacyScopeClass, configType))
        }
    }

    /** Immutable generated value whose constructor parameters are also properties. */
    private fun immutableValueType(
        type: ClassName,
        members: List<Pair<String, com.squareup.kotlinpoet.TypeName>>,
    ): TypeSpec = classType(type) {
        if (members.isNotEmpty()) {
            addModifiers(KModifier.DATA)
            primaryConstructor {
                for ((name, memberType) in members) parameter(name, memberType)
            }
            for ((name, memberType) in members) {
                property(name, memberType) { initializer(name) }
            }
        }
    }

    private fun buildWriteCandidate(
        candidateClass: ClassName,
        entityClass: ClassName,
        fields: List<Field>,
        edgeFks: List<EdgeFk>,
    ): TypeSpec {
        val members = buildList {
            fields.forEach { field ->
                add(field.apiName to field.resolvedTypeName().copy(nullable = field.nullable))
            }
            edgeFks.forEach { fk ->
                add(fk.propertyName to fk.idType.toTypeName().copy(nullable = !fk.required))
            }
        }
        return immutableValueType(candidateClass, members).toBuilder()
            .addKdoc(RULE_INPUT_KDOC)
            .addSuperinterface(WRITE_CANDIDATE.parameterizedBy(entityClass))
            .build()
    }

    /**
     * Per-entity update patch type. Each mutable field and edge FK is a
     * `FieldPatch<T>` defaulting to `Unset`. Immutable fields are excluded
     * because the generated update path never writes them. Privacy and
     * validation rules see both the requested patch (caller/hook intent)
     * and the effective patch (after framework update defaults).
     */
    private fun buildUpdatePatch(
        patchClass: ClassName,
        fields: List<Field>,
        edgeFks: List<EdgeFk>,
    ): TypeSpec {
        val members = buildList {
            for (field in fields) {
            if (field.immutable) continue
            val propName = field.apiName
            val valueType = field.resolvedTypeName().copy(nullable = field.nullable)
            val patchType = FIELD_PATCH.parameterizedBy(valueType)
                add(propName to patchType)
            }
            for (fk in edgeFks) {
            // Immutable FKs can't be patched on update — they're
            // create-only — so omit them from the patch type to mirror
            // the immutable-scalar skip above.
            if (fk.immutable) continue
            val valueType = fk.idType.toTypeName().copy(nullable = !fk.required)
            val patchType = FIELD_PATCH.parameterizedBy(valueType)
                add(fk.propertyName to patchType)
            }
        }
        if (members.isEmpty()) return classType(patchClass) {}
        return classType(patchClass) {
            addModifiers(KModifier.DATA)
            primaryConstructor {
                for ((name, type) in members) {
                    parameter(name, type) { defaultValue("%T.Unset", FIELD_PATCH) }
                }
            }
            for ((name, type) in members) {
                property(name, type) { initializer(name) }
            }
        }
    }

    /**
     * Per-entity aggregator of pending link-table M2M edge ops surfaced
     * read-only to update hooks. One typed
     * `PendingEdgeOps<TargetIdType>` field per helper-eligible edge,
     * defaulting to an empty instance so callers can construct the
     * aggregator with no overrides.
     *
     * For schemas with zero helper-eligible M2M edges, the aggregator
     * is an empty class (`class ${Schema}PendingEdgeOps`) — `data class`
     * doesn't allow zero parameters, but the type still exists so the
     * before-update hook state can carry a non-null `pendingEdges` field
     * with a uniform shape across entities.
     */
    private fun buildPendingEdgeOpsAggregator(
        aggregatorClass: ClassName,
        entityClass: ClassName,
        helperEligibleEdges: List<HelperEligibleM2M>,
    ): TypeSpec {
        if (helperEligibleEdges.isEmpty()) {
            return classType(aggregatorClass) {
                addSuperinterface(UPDATE_PENDING_EDGES.parameterizedBy(entityClass))
                primaryConstructor {}
            }
        }
        return classType(aggregatorClass) {
            addModifiers(KModifier.DATA)
            addSuperinterface(UPDATE_PENDING_EDGES.parameterizedBy(entityClass))
            primaryConstructor {
                for (edge in helperEligibleEdges) {
                    parameter(
                        edge.mutatorPropertyName,
                        PENDING_EDGE_OPS.parameterizedBy(edge.targetIdTypeName),
                    ) { defaultValue("%T()", PENDING_EDGE_OPS) }
                }
            }
            for (edge in helperEligibleEdges) {
                property(
                    edge.mutatorPropertyName,
                    PENDING_EDGE_OPS.parameterizedBy(edge.targetIdTypeName),
                ) { initializer(edge.mutatorPropertyName) }
            }
        }
    }

    /**
     * Per-entity aggregator of computed `EdgeChanges<TargetIdType>`
     * surfaced on update privacy and validation items. Mirrors
     * [buildPendingEdgeOpsAggregator]'s shape but
     * carries the full [EdgeChanges] (caller intent + computed
     * `added`/`removed` deltas) per edge. Empty class for schemas with
     * zero helper-eligible M2M edges so the item shape is uniform.
     */
    private fun buildEdgeChangesViewAggregator(
        aggregatorClass: ClassName,
        helperEligibleEdges: List<HelperEligibleM2M>,
    ): TypeSpec {
        if (helperEligibleEdges.isEmpty()) {
            return classType(aggregatorClass) { primaryConstructor {} }
        }
        return classType(aggregatorClass) {
            addModifiers(KModifier.DATA)
            primaryConstructor {
                for (edge in helperEligibleEdges) {
                    parameter(
                        edge.mutatorPropertyName,
                        EDGE_CHANGES.parameterizedBy(edge.targetIdTypeName),
                    ) { defaultValue("%T()", EDGE_CHANGES) }
                }
            }
            for (edge in helperEligibleEdges) {
                property(
                    edge.mutatorPropertyName,
                    EDGE_CHANGES.parameterizedBy(edge.targetIdTypeName),
                ) { initializer(edge.mutatorPropertyName) }
            }
        }
    }

    private fun buildPrivacyScope(
        scopeClass: ClassName,
        configType: TypeName,
        readClientClass: ClassName,
        entityClass: ClassName,
        candidateClass: ClassName,
        updateInput: ClassName,
        deleteInput: ClassName,
    ): TypeSpec {
        return classType(scopeClass) {
            superclass(
                ENTITY_PRIVACY_SCOPE.parameterizedBy(
                    viewer,
                    readClientClass,
                    entityClass,
                    candidateClass,
                    updateInput,
                    deleteInput,
                ),
            )
            addSuperclassConstructorParameter("config")
            primaryConstructor {
                addModifiers(KModifier.INTERNAL)
                parameter("config", configType)
            }
        }
    }

    private fun buildPolicyScope(
        entityName: String,
        policyScopeClass: ClassName,
        privacyScopeClass: ClassName,
        configType: TypeName,
    ): TypeSpec {
        val validationConfigType = entityValidationConfigType(packageName, entityName)
        val validationScopeClass = ClassName(packageName, "${entityName}ValidationScope")
        val privacyBlockLambda = com.squareup.kotlinpoet.LambdaTypeName.get(
            receiver = privacyScopeClass,
            returnType = UNIT,
        )
        val validationBlockLambda = com.squareup.kotlinpoet.LambdaTypeName.get(
            receiver = validationScopeClass,
            returnType = UNIT,
        )
        return classType(policyScopeClass) {
            primaryConstructor {
                addModifiers(KModifier.INTERNAL)
                parameter("privacyConfig", configType)
                parameter("validationConfig", validationConfigType)
            }
            property("privacyConfig", configType) {
                addModifiers(KModifier.PRIVATE)
                initializer("privacyConfig")
            }
            property("validationConfig", validationConfigType) {
                addModifiers(KModifier.PRIVATE)
                initializer("validationConfig")
            }
            function("privacy") {
                parameter("block", privacyBlockLambda)
                statement("%T(privacyConfig).apply(block)", privacyScopeClass)
            }
            function("validation") {
                parameter("block", validationBlockLambda)
                statement("%T(validationConfig).apply(block)", validationScopeClass)
            }
        }
    }
}
