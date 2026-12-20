package entkt.codegen.client

import com.squareup.kotlinpoet.AnnotationSpec
import com.squareup.kotlinpoet.ClassName
import com.squareup.kotlinpoet.CodeBlock
import com.squareup.kotlinpoet.FileSpec
import com.squareup.kotlinpoet.FunSpec
import com.squareup.kotlinpoet.KModifier
import com.squareup.kotlinpoet.LambdaTypeName
import com.squareup.kotlinpoet.MemberName
import com.squareup.kotlinpoet.NameAllocator
import com.squareup.kotlinpoet.ParameterSpec
import com.squareup.kotlinpoet.ParameterizedTypeName.Companion.parameterizedBy
import com.squareup.kotlinpoet.TypeName
import com.squareup.kotlinpoet.TypeVariableName
import com.squareup.kotlinpoet.UNIT
import entkt.codegen.apiName
import entkt.codegen.entityName
import entkt.codegen.kotlinpoet.MUST_USE_RETURN_VALUES
import entkt.codegen.kotlinpoet.annotation
import entkt.codegen.kotlinpoet.classType
import entkt.codegen.kotlinpoet.codeBlock
import entkt.codegen.kotlinpoet.function
import entkt.codegen.kotlinpoet.getter
import entkt.codegen.kotlinpoet.kotlinFile
import entkt.codegen.kotlinpoet.parameter
import entkt.codegen.kotlinpoet.primaryConstructor
import entkt.codegen.kotlinpoet.property
import entkt.codegen.kotlinpoet.statement
import entkt.codegen.metadata.computeEdgeFks
import entkt.codegen.metadata.entityPrivacyConfigType
import entkt.codegen.metadata.entityValidationConfigType
import entkt.codegen.metadata.idStrategyName
import entkt.codegen.metadata.resolvedTypeName
import entkt.codegen.metadata.scalarFields
import entkt.codegen.metadata.toTypeName
import entkt.codegen.query.indexHelperTree
import entkt.schema.EntSchema

/**
 * Wires a schema's objects into its ID-specific runtime repository base.
 * Common entry points, pending-mutation binding, and executor invocation are inherited;
 * generated members construct schema-specific values and select the transaction-bound repo.
 *
 * The client supplies the repository's runtime context, hooks, privacy,
 * and validation configuration through the constructor. A repository is
 * therefore complete as soon as it is visible; no attach or apply phase is
 * required after construction.
 */
internal class RepoGenerator(
    private val packageName: String,
    private val viewer: ClassName,
) {
    companion object {
        private val DRIVER = ClassName("entkt.runtime.driver", "DatabaseDriver")
        private val ENT_CLIENT_NAME = "EntClient"
        private val BUILD_CREATE_OPERATIONS =
            MemberName("entkt.runtime.mutation.execution", "buildCreateOperations")
        private val BUILD_UPDATE_OPERATION =
            MemberName("entkt.runtime.mutation.execution", "buildUpdateOperation")
        private val BUILD_DELETE_MUTATION_OPERATION =
            MemberName("entkt.runtime.mutation.execution", "buildDeleteMutationOperation")
        private val BUILD_DELETE_MANY_MUTATION_OPERATION =
            MemberName("entkt.runtime.mutation.execution", "buildDeleteManyMutationOperation")
        private val GENERATED_ID_REPOSITORY = ClassName("entkt.runtime.repository", "GeneratedIdRepository")
        private val EXPLICIT_ID_REPOSITORY = ClassName("entkt.runtime.repository", "ExplicitIdRepository")
        private val TRANSACTION_SCOPE = ClassName("entkt.runtime.result", "TransactionScope")
        private val TRANSACTION_RESULT = ClassName("entkt.runtime.result", "TransactionResult")
        private val PENDING_CREATE_MUTATION = ClassName("entkt.runtime.mutation", "PendingCreateMutation")
    }

    fun generateFileSpec(schema: EntSchema): FileSpec {
        val entityName = schema.entityName
        val className = "${entityName}Repo"
        val entityClass = ClassName(packageName, entityName)
        val createDraftClass = ClassName(packageName, "${entityName}CreateDraft")
        val updateDraftClass = ClassName(packageName, "${entityName}UpdateDraft")
        val entityDescriptorClass = ClassName(packageName, "${entityName}Descriptor")
        val queryClass = ClassName(packageName, "${entityName}Query")
        val indexesClass = ClassName(packageName, "${entityName}Indexes")
        val hooksType = entityHooksType(packageName, entityName)
        val privacyConfigType = entityPrivacyConfigType(packageName, entityName, viewer)
        val validationConfigType = entityValidationConfigType(packageName, entityName)
        val clientClass = ClassName(packageName, ENT_CLIENT_NAME)
        val ruleClientClass = ClassName(packageName, "ReadOnlyEntClient")
        val idType = schema.id.type.toTypeName()
        val generatedId = idStrategyName(schema) != "EXPLICIT"
        val repositoryBase = (if (generatedId) GENERATED_ID_REPOSITORY else EXPLICIT_ID_REPOSITORY).parameterizedBy(
            viewer, entityClass, idType, createDraftClass, updateDraftClass, queryClass, ruleClientClass,
        )

        val typeSpec = classType(className) {
            addAnnotation(MUST_USE_RETURN_VALUES)
            superclass(repositoryBase)
            addSuperclassConstructorParameter(codeBlock {
                // Supertype arguments use six spaces; expressions add their own nested indentation.
                add("\n")
                repeat(3) { indent() }
                add("entity = %T,\n", entityDescriptorClass)
                add("driver = driver,\n")
                add("mutationExecutor = client.mutationExecutor,\n")
                add("loadPrivacyRules = configuredPrivacy.loadRules,\n")
                add("createOperations = %L,\n", createOperationsExpression(entityName))
                add("updateOperation = %L,\n", updateOperationExpression(entityName))
                add("deleteOperation = %L,\n", deleteOperationExpression(entityName, many = false))
                add("deleteManyOperation = %L,\n", deleteOperationExpression(entityName, many = true))
                add("defaultUpdateConsistency = client.defaultUpdateConsistency,\n")
                add("defaultRelationshipLocking = client.defaultRelationshipLocking,\n")
                repeat(3) { unindent() }
                add("    ")
            })
            // The repo is the entity's read surface: query terminals reach
            // `evaluateLoadPrivacy(...)` through the
            // EntReadRuntime contract's `${prop}: ${Entity}ReadSurface`
            // accessor, which EntClient overrides with this repo.
            addSuperinterface(ClassName(packageName, "${entityName}ReadSurface"))
            primaryConstructor {
                addModifiers(KModifier.INTERNAL)
                parameter("driver", DRIVER)
                parameter("client", clientClass)
                parameter("configuredHooks", hooksType)
                parameter("configuredPrivacy", privacyConfigType)
                parameter("configuredValidation", validationConfigType)
            }
            property("driver", DRIVER) {
                addModifiers(KModifier.PRIVATE)
                initializer("driver")
            }
            // Private so a repository exposed through EntTransactionClient
            // cannot leak its hidden full EntClient and restore the nested
            // transaction entry point.
            property("client", clientClass) {
                addModifiers(KModifier.PRIVATE)
                initializer("client")
            }
            property("ruleClient", ruleClientClass) {
                addModifiers(KModifier.PROTECTED, KModifier.OVERRIDE)
                getter { statement("return client.readOnlyClient") }
            }
            // Index-helper namespace. Emitted only when the schema has at
            // least one eligible index (matching the conditional
            // `${entityName}Indexes` file).
            if (indexHelperTree(schema) != null) {
                addProperty(buildIndexesProperty(indexesClass, clientRef = "client"))
            }
            function("newQuery", queryClass) {
                addModifiers(KModifier.PROTECTED, KModifier.OVERRIDE)
                statement("return %T(driver, client)", queryClass)
            }
            addFunction(buildQueryEntry(entityClass, queryClass, clientRef = "client"))
            function("newUpdateDraft", updateDraftClass) {
                addModifiers(KModifier.PROTECTED, KModifier.OVERRIDE)
                statement("return %T()", updateDraftClass)
            }
            function("newCreateDraft", createDraftClass) {
                addModifiers(KModifier.PROTECTED, KModifier.OVERRIDE)
                if (generatedId) {
                    statement("return %T()", createDraftClass)
                } else {
                    parameter("id", idType)
                    statement("return %T(id = id)", createDraftClass)
                }
            }
            addFunction(buildRequiredCreateEntry(schema))
            addFunction(buildWithTransaction(repositoryBase, entityName, schema.clientName))
        }

        // The repo class implements the `@EntktInternal`-guarded
        // `${entityName}ReadSurface`; the file-level OptIn consumes the
        // requirement at the declaration site without propagating it to
        // application code using the repo.
        return kotlinFile(packageName, className) {
            addAnnotation(annotation(ClassName("kotlin", "OptIn")) {
                useSiteTarget(AnnotationSpec.UseSiteTarget.FILE)
                addMember("%T::class", ClassName("entkt.query", "EntktInternal"))
            })
            addType(typeSpec)
        }
    }

    /** Supply schema-required values, then delegate draft construction and execution binding. */
    private fun buildRequiredCreateEntry(schema: EntSchema): FunSpec {
        val entityName = schema.entityName
        val entityClass = ClassName(packageName, entityName)
        val draftClass = ClassName(packageName, "${entityName}CreateDraft")
        val explicitId = idStrategyName(schema) == "EXPLICIT"
        val requiredFields = scalarFields(schema)
            .filter { !it.nullable && it.default == null }
            .map { parameter(it.apiName, it.resolvedTypeName()) } +
            computeEdgeFks(schema)
                .filter { it.required && it.default == null }
                .map { parameter(it.propertyName, it.idType.toTypeName()) }

        return function("create", PENDING_CREATE_MUTATION.parameterizedBy(viewer, draftClass, entityClass)) {
            addKdoc(
                "Start a pending creation with every non-null field that has no schema default.\n" +
                    "Defaults, hooks, privacy, and validation run when the mutation is saved.\n",
            )
            if (explicitId) {
                parameter("id", schema.id.type.toTypeName())
            }
            addParameters(requiredFields)

            if (requiredFields.isEmpty()) {
                // Keep the inherited block overload; another one would have the same signature.
                if (explicitId) {
                    statement("return super.create(id = id, block = {})")
                } else {
                    statement("return super.create(block = {})")
                }
            } else {
                val names = NameAllocator()
                names.newName("id")
                requiredFields.forEach { names.newName(it.name) }
                val blockName = names.newName("block")
                parameter(blockName, LambdaTypeName.get(receiver = draftClass, returnType = UNIT)) {
                    defaultValue("{}")
                }
                addKdoc("Required values are assigned before [%N] configures the draft.\n", blockName)

                if (explicitId) {
                    beginControlFlow("return super.create(id)")
                } else {
                    beginControlFlow("return super.create")
                }
                for (field in requiredFields) {
                    statement("this.%N = %N", field, field)
                }
                statement("%N()", blockName)
                endControlFlow()
            }
        }
    }

    private fun updateOperationExpression(entityName: String): CodeBlock {
        val adapterClass = ClassName(packageName, "${entityName}UpdateAdapter")
        return codeBlock {
            add("%M(\n", BUILD_UPDATE_OPERATION)
            indent()
            add("entity = %T,\n", ClassName(packageName, "${entityName}Descriptor"))
            add("privacy = configuredPrivacy,\n")
            add("validation = configuredValidation,\n")
            add("adapter = %T(driver, client.hookClientScopeForInternalUse),\n", adapterClass)
            add("beforeSave = configuredHooks.beforeSave.hooks,\n")
            add("beforeUpdate = configuredHooks.beforeUpdate.hooks,\n")
            add("afterUpdate = configuredHooks.afterUpdate.hooks,\n")
            unindent()
            add(")")
        }
    }

    private fun deleteOperationExpression(entityName: String, many: Boolean): CodeBlock = codeBlock {
        add("%M(\n", if (many) BUILD_DELETE_MANY_MUTATION_OPERATION else BUILD_DELETE_MUTATION_OPERATION)
        indent()
        add("entity = %T,\n", ClassName(packageName, "${entityName}Descriptor"))
        add("converter = %T,\n", ClassName(packageName, "${entityName}DeleteConverter"))
        add("privacy = configuredPrivacy,\n")
        add("validation = configuredValidation,\n")
        if (many) {
            add("driver = driver,\n")
            add("readExecutionHost = client,\n")
        }
        add("beforeDelete = configuredHooks.beforeDelete.hooks,\n")
        add("afterDelete = configuredHooks.afterDelete.hooks,\n")
        unindent()
        add(")")
    }

    /** One schema-specific transaction lookup shared by all inherited bulk terminals. */
    private fun buildWithTransaction(repositoryBase: TypeName, entityName: String, clientName: String): FunSpec {
        // The type parameter must not shadow a type named in [repositoryBase].
        val names = NameAllocator()
        names.newName(entityName)
        names.newName(viewer.simpleName)
        val result = TypeVariableName(names.newName("Result"))
        return function("withTransaction", TRANSACTION_RESULT.parameterizedBy(result)) {
            addModifiers(KModifier.PROTECTED, KModifier.OVERRIDE)
            addTypeVariable(result)
            parameter(
                "block",
                LambdaTypeName.get(
                    receiver = TRANSACTION_SCOPE,
                    parameters = listOf(ParameterSpec.unnamed(repositoryBase)),
                    returnType = result,
                ),
            )
            statement("return client.withTransaction { tx -> block(tx.%N) }", clientName)
        }
    }

    private fun createOperationsExpression(entityName: String): CodeBlock = codeBlock {
        add("%M(\n", BUILD_CREATE_OPERATIONS)
        indent()
        add("entity = %T,\n", ClassName(packageName, "${entityName}Descriptor"))
        add("converter = %T(driver, client.hookClientScopeForInternalUse),\n", ClassName(packageName, "${entityName}CreateConverter"))
        add("privacy = configuredPrivacy,\n")
        add("validation = configuredValidation,\n")
        add("beforeSave = configuredHooks.beforeSave.hooks,\n")
        add("beforeCreate = configuredHooks.beforeCreate.hooks,\n")
        add("afterCreate = configuredHooks.afterCreate.hooks,\n")
        unindent()
        add(")")
    }
}
