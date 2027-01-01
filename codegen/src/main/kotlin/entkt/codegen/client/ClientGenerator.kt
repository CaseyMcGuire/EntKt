package entkt.codegen.client

import com.squareup.kotlinpoet.ClassName
import com.squareup.kotlinpoet.CodeBlock
import com.squareup.kotlinpoet.FileSpec
import com.squareup.kotlinpoet.FunSpec
import com.squareup.kotlinpoet.KModifier
import com.squareup.kotlinpoet.LambdaTypeName
import com.squareup.kotlinpoet.NameAllocator
import com.squareup.kotlinpoet.ParameterizedTypeName.Companion.parameterizedBy
import com.squareup.kotlinpoet.PropertySpec
import com.squareup.kotlinpoet.STAR
import com.squareup.kotlinpoet.TypeSpec
import com.squareup.kotlinpoet.TypeVariableName
import com.squareup.kotlinpoet.UNIT
import entkt.codegen.GeneratedClassNames
import entkt.codegen.kotlinpoet.ENTKT_INTERNAL
import entkt.codegen.kotlinpoet.MUST_USE_RETURN_VALUES
import entkt.codegen.kotlinpoet.annotation
import entkt.codegen.kotlinpoet.classType
import entkt.codegen.kotlinpoet.codeBlock
import entkt.codegen.kotlinpoet.constructor
import entkt.codegen.kotlinpoet.entktInternalFileOptIn
import entkt.codegen.kotlinpoet.function
import entkt.codegen.kotlinpoet.kotlinFile
import entkt.codegen.kotlinpoet.parameter
import entkt.codegen.kotlinpoet.primaryConstructor
import entkt.codegen.kotlinpoet.property
import entkt.codegen.kotlinpoet.statement
import entkt.codegen.metadata.ENTITY_SCHEMA
import entkt.codegen.metadata.EntityGenerationSpec
import entkt.codegen.metadata.viewerContextType

/**
 * Generates `EntClient`, which holds every entity's repository. It takes a [DatabaseDriver] and
 * an optional configuration block:
 *
 * ```kotlin
 * val client = EntClient(driver) {
 *     hooks {
 *         users {
 *             beforeSave { it.updatedAt = Instant.now() }
 *         }
 *     }
 * }
 * ```
 *
 * The configuration is copied before the repositories are built, and each repository gets its
 * hooks and rules through its constructor. Transaction clients use the same copy.
 */
internal class ClientGenerator(
  private val packageName: String,
  private val viewer: ClassName,
) {
  companion object {
    private val DRIVER = ClassName("entkt.runtime.driver", "DatabaseDriver")
    private val CLIENT_TRANSACTION_BINDING = ClassName("entkt.runtime.result", "ClientTransactionBinding")
    private val ABSTRACT_ENT_CLIENT = ClassName("entkt.runtime.repository", "AbstractEntClient")
    private val PRIVACY_EVALUATION = ClassName("entkt.runtime.privacy", "PrivacyEvaluation")
    private val ENT_ENTITY = ClassName("entkt.runtime.entity", "EntEntity")
    private val ENTITY_MAPPING = ClassName("entkt.runtime.entity", "EntityMapping")
    private val LIST = ClassName("kotlin.collections", "List")
  }

  private val classNames = GeneratedClassNames(packageName)
  private val viewerContext = viewerContextType(viewer)

  /**
   * Repositories are declared in the order of [entitySpecsInDependencyOrder], so that an entity's schema
   * is registered after the ones its foreign keys point to, such as User before Friendship.
   */
  fun generateFileSpec(entitySpecsInDependencyOrder: List<EntityGenerationSpec>): FileSpec {
    val clientClass = classNames.entClient
    val readWriteClientClass = classNames.readWriteEntClient
    val configClass = classNames.entClientConfig
    val configLambda = LambdaTypeName.get(
      receiver = configClass,
      returnType = UNIT,
    )

    // The file opts in to `EntktInternal` because the client calls the base class's constructor,
    // which is marked with it.
    val typeSpec = classType(classNames.entClient) {
      addAnnotation(MUST_USE_RETURN_VALUES)
      // The base class hosts the reads of the client's queries, query scopes and index helpers. It
      // registers every schema while it is constructed, before any repository here registers its own.
      superclass(ABSTRACT_ENT_CLIENT.parameterizedBy(viewer, readWriteClientClass))
      addSuperclassConstructorParameter(
        "\n  driver = driver,\n" +
          "  schemas = SCHEMAS,\n" +
          "  transactionRequirement = configuration.transactionRequirement,\n" +
          "  transactionBinding = transactionBinding,\n" +
          "  defaultUpdateConsistency = configuration.defaultUpdateConsistency,\n" +
          "  defaultRelationshipLocking = configuration.defaultRelationshipLocking,\n" +
          "  entityInterceptors = configuration.interceptorsConfig.config,\n",
      )
      addSuperinterface(readWriteClientClass)
      primaryConstructor {
        addModifiers(KModifier.PRIVATE)
        parameter("driver", DRIVER)
        parameter("configuration", configClass)
        parameter("transactionBinding", CLIENT_TRANSACTION_BINDING)
      }
      addFunction(constructor {
        parameter("driver", DRIVER)
        parameter("config", configLambda) { defaultValue("{}") }
        callThisConstructor(
          CodeBlock.of("driver"),
          CodeBlock.of("%T().apply(config).deepCopy()", configClass),
          CodeBlock.of("%T.forRootClient(driver)", CLIENT_TRANSACTION_BINDING),
        )
      })
      property("configuration", configClass) {
        addModifiers(KModifier.PRIVATE)
        initializer("configuration")
      }
      addProperties(entitySpecsInDependencyOrder.map { buildRepoProperty(it) })
      addFunction(buildEvaluateLoadPrivacy(entitySpecsInDependencyOrder))
      addFunction(buildBuildTransactionClient(clientClass, readWriteClientClass))
      addType(buildCompanionObject(entitySpecsInDependencyOrder))
    }

    return kotlinFile(packageName, requireNotNull(typeSpec.name)) {
      addAnnotation(entktInternalFileOptIn())
      addType(typeSpec)
    }
  }

  /** The factory the base class's `withTransaction` calls for the client of one transaction. */
  private fun buildBuildTransactionClient(clientClass: ClassName, readWriteClientClass: ClassName): FunSpec =
    function("buildTransactionClient", readWriteClientClass) {
      // The marker on the override keeps application code from building a transaction's client.
      addAnnotation(ENTKT_INTERNAL)
      addModifiers(KModifier.PROTECTED, KModifier.OVERRIDE)
      parameter("transactionDriver", DRIVER)
      parameter("transactionBinding", CLIENT_TRANSACTION_BINDING)
      statement("return %T(transactionDriver, configuration, transactionBinding)", clientClass)
    }

  private fun buildCompanionObject(entitySpecs: List<EntityGenerationSpec>): TypeSpec {
    val listType = ClassName("kotlin.collections", "List")
      .parameterizedBy(ENTITY_SCHEMA)
    val value = codeBlock {
      add("listOf(\n")
      for ((index, entitySpec) in entitySpecs.withIndex()) {
        val suffix = if (index < entitySpecs.lastIndex) "," else ""
        add("  %T.SCHEMA$suffix\n", classNames.entity(entitySpec.entityName))
      }
      add(")")
    }
    return entkt.codegen.kotlinpoet.companionObject {
      property("SCHEMAS", listType) { initializer(value) }
    }
  }

  private fun buildRepoProperty(entitySpec: EntityGenerationSpec): PropertySpec {
    val repoClass = classNames.repo(entitySpec.entityName)
    val propertyName = entitySpec.clientName
    return property(propertyName, repoClass) {
      addModifiers(KModifier.OVERRIDE)
      initializer(
        "%T(\n" +
          "  driver = driver,\n" +
          "  client = this,\n" +
          "  configuredHooks = configuration.hooksConfig.%L,\n" +
          "  configuredPrivacy = configuration.policiesConfig.%LPrivacyConfig,\n" +
          "  configuredValidation = configuration.policiesConfig.%LValidationConfig,\n" +
          ")",
        repoClass,
        propertyName,
        propertyName,
        propertyName,
      )
    }
  }

  /**
   * The LOAD-privacy dispatch that the runtime's `ReadQueryExecutionHost` asks of the client. One graph load
   * can cover several entity types, so the runtime passes the entity's mapping and the client picks the
   * repository.
   */
  private fun buildEvaluateLoadPrivacy(entitySpecs: List<EntityGenerationSpec>): FunSpec {
    // A type parameter shadows an imported class of the same name, so it must not
    // take the simple name of the viewer type or of an entity this function names.
    val names = NameAllocator()
    names.newName(viewer.simpleName)
    for (entitySpec in entitySpecs) {
      names.newName(entitySpec.entityName)
    }
    val entityType = TypeVariableName(names.newName("Entity"), ENT_ENTITY.parameterizedBy(STAR))

    val body = codeBlock {
      add("return when (entity) {\n")
      for (entitySpec in entitySpecs) {
        add(
          "  %T -> this.%N.evaluateLoadPrivacy(\n" +
            "    viewerContext,\n" +
            "    entities as %T<%T>,\n" +
            "  ) as %T<%L>\n",
          classNames.descriptor(entitySpec.entityName),
          entitySpec.clientName,
          LIST,
          classNames.entity(entitySpec.entityName),
          PRIVACY_EVALUATION,
          entityType,
        )
      }
      add(
        "  else -> error(%P)\n",
        "No LOAD-privacy evaluator is registered for entity '${'$'}{entity.entityName}'",
      )
      add("}\n")
    }

    return function(
      "evaluate",
      returnType = PRIVACY_EVALUATION.parameterizedBy(entityType),
    ) {
      // The marker on the override keeps application code from calling the dispatch.
      addAnnotation(ENTKT_INTERNAL)
      addAnnotation(
        annotation(ClassName("kotlin", "Suppress")) {
          addMember("%S", "UNCHECKED_CAST")
        },
      )
      addModifiers(KModifier.OVERRIDE)
      addTypeVariable(entityType)
      parameter("entity", ENTITY_MAPPING.parameterizedBy(entityType))
      parameter("viewerContext", viewerContext)
      parameter("entities", LIST.parameterizedBy(entityType))
      addCode(body)
    }
  }
}
