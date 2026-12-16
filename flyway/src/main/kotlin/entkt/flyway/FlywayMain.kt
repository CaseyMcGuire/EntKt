package entkt.flyway

import entkt.codegen.EntitySchemaBuilder
import entkt.codegen.SchemaCollectionException
import entkt.codegen.SchemaCollector
import entkt.codegen.SchemaInspector
import entkt.codegen.validation.SchemaValidationResult
import entkt.migrations.ManualMigrationRequiredException
import entkt.migrations.ManualMode
import entkt.runtime.driver.EntitySchema
import java.io.File
import java.nio.file.Path
import kotlin.system.exitProcess

/**
 * CLI entry point for the Flyway shadow migration workflow.
 *
 * Scans the runtime classpath for EntSchema classes, validates them,
 * then dispatches to [FlywayMigrationWorkflow] for the requested
 * command. A fresh Docker-backed Postgres container is started for
 * each invocation and destroyed when it completes.
 *
 * Usage from a Gradle JavaExec task:
 * ```kotlin
 * tasks.register<JavaExec>("generateFlywayMigration") {
 *     classpath = codegenRunner
 *     mainClass.set("entkt.flyway.FlywayMainKt")
 *     args("generate", migrationsDir.absolutePath)
 *     args("--description=add_posts")
 * }
 * ```
 *
 * Args: `<command> <migrationsDir> [options]`
 *
 * Commands: `validate`, `generate`, `verify`
 *
 * Options:
 * - `--image=<image>` or env `ENTKT_FLYWAY_POSTGRES_IMAGE` (default: pgvector/pgvector:pg16,
 *   a drop-in Postgres superset so vector schemas' `CREATE EXTENSION "vector"` works)
 * - `--db=<name>` or env `ENTKT_FLYWAY_POSTGRES_DB` (default: entkt_shadow)
 * - `--user=<user>` or env `ENTKT_FLYWAY_POSTGRES_USER` (default: postgres)
 * - `--password=<pass>` or env `ENTKT_FLYWAY_POSTGRES_PASSWORD` (default: postgres)
 * - `--exclude-tables=<t1,t2,...>` exclude these tables from management
 * - `--description=<desc>` (default: "migration")
 * - `--manual-mode=<FAIL|ACKNOWLEDGE_AND_ADVANCE>` (default: FAIL)
 */
fun main(args: Array<String>) {
    try {
        runFlywayCommand(args)
    } catch (failure: FlywayCommandFailure) {
        exitWithFailure(failure.message)
    } catch (e: SchemaCollectionException) {
        exitWithFailure(
            "Schema collection failed:\n" +
                "  - ${e.message}",
        )
    } catch (e: ManualMigrationRequiredException) {
        exitWithFailure(e.message)
    } catch (e: VerificationFailedException) {
        exitWithFailure(e.message)
    } catch (e: IllegalArgumentException) {
        exitWithFailure("Configuration error: ${e.message}")
    }
}

/** Print [message] to stderr, if there is one, and exit with a failure. */
private fun exitWithFailure(message: String?): Nothing {
    if (message != null) {
        System.err.println(message)
    }
    exitProcess(1)
}

/**
 * A step of the command failed. [message] goes to stderr. It is null when
 * the step has already printed its own report.
 */
private class FlywayCommandFailure(message: String?) : RuntimeException(message)

private fun runFlywayCommand(args: Array<String>) {
    if (args.size < 2) {
        throw FlywayCommandFailure("Usage: FlywayMain <validate|generate|verify> <migrationsDir> [options]")
    }

    val command = args[0]
    val migrationsDir = Path.of(args[1])
    val options = parseOptions(args.drop(2))
    val shadowDockerConfig = resolveShadowDockerConfig(options)

    // Scan and validate schemas
    val classpath = System.getProperty("java.class.path")
        .split(File.pathSeparator)
        .map { File(it) }
    val schemas = SchemaCollector(classpath).collectSchemas()
    if (schemas.isEmpty()) {
        throw FlywayCommandFailure("No EntSchema classes found on the classpath")
    }

    val validation = SchemaInspector.validate(schemas)
    if (validation is SchemaValidationResult.Invalid) {
        val messageLines = mutableListOf("Schema validation failed:")
        for (reason in validation.reasons) {
            messageLines.add("  - $reason")
        }
        throw FlywayCommandFailure(messageLines.joinToString("\n"))
    }

    val entitySchemas = EntitySchemaBuilder.buildEntitySchemas(schemas)
    val excludedTableNames = parseExcludedTableNames(options)
    val workflow = FlywayMigrationWorkflow(shadowDockerConfig, excludedTableNames)
    val description = options["description"] ?: "migration"
    val manualMode = parseManualMode(options)

    when (command) {
        "validate" -> runValidateCommand(workflow, entitySchemas, migrationsDir)
        "generate" -> runGenerateCommand(workflow, entitySchemas, migrationsDir, description, manualMode)
        "verify" -> runVerifyCommand(workflow, entitySchemas, migrationsDir, description, manualMode)
        else -> throw FlywayCommandFailure(
            "Unknown command: $command\n" +
                "Valid commands: validate, generate, verify",
        )
    }
}

private fun parseOptions(args: List<String>): Map<String, String> {
    val options = mutableMapOf<String, String>()
    for (arg in args) {
        if (arg.startsWith("--")) {
            val stripped = arg.removePrefix("--")
            val eqIndex = stripped.indexOf('=')
            if (eqIndex >= 0) {
                options[stripped.substring(0, eqIndex)] = stripped.substring(eqIndex + 1)
            } else {
                options[stripped] = ""
            }
        }
    }
    return options
}

/** Resolve each setting from its CLI option, then its environment variable, then the default. */
private fun resolveShadowDockerConfig(options: Map<String, String>): ShadowDockerConfig {
    return ShadowDockerConfig(
        image = options["image"]
            ?: System.getenv("ENTKT_FLYWAY_POSTGRES_IMAGE")
            ?: ShadowDockerConfig().image,
        databaseName = options["db"]
            ?: System.getenv("ENTKT_FLYWAY_POSTGRES_DB")
            ?: "entkt_shadow",
        user = options["user"]
            ?: System.getenv("ENTKT_FLYWAY_POSTGRES_USER")
            ?: "postgres",
        password = options["password"]
            ?: System.getenv("ENTKT_FLYWAY_POSTGRES_PASSWORD")
            ?: "postgres",
    )
}

/** The table names listed in `--exclude-tables`, separated by commas. */
private fun parseExcludedTableNames(options: Map<String, String>): Set<String> {
    val commaSeparatedNames = options["exclude-tables"] ?: return emptySet()
    return commaSeparatedNames
        .split(",")
        .map { it.trim() }
        .filter { it.isNotEmpty() }
        .toSet()
}

/** The mode chosen by `--manual-mode`, or FAIL when it is absent or not recognised. */
private fun parseManualMode(options: Map<String, String>): ManualMode {
    return when (options["manual-mode"]?.uppercase()) {
        "ACKNOWLEDGE_AND_ADVANCE" -> ManualMode.ACKNOWLEDGE_AND_ADVANCE
        else -> ManualMode.FAIL
    }
}

/** Report schema drift, and fail when there is any. */
private fun runValidateCommand(
    workflow: FlywayMigrationWorkflow,
    entitySchemas: List<EntitySchema>,
    migrationsDir: Path,
) {
    val result = workflow.detectSchemaDrift(entitySchemas, migrationsDir)
    if (result.hasDrift) {
        println("Schema drift detected:")
        for (op in result.ops) println("  - ${entkt.migrations.describeOp(op)}")
        for (op in result.manual) println("  - [manual] ${entkt.migrations.describeOp(op)}")
        // The report above is the whole message.
        throw FlywayCommandFailure(message = null)
    } else {
        println("No schema drift detected.")
    }
}

/** Write the next migration file and report what was generated. */
private fun runGenerateCommand(
    workflow: FlywayMigrationWorkflow,
    entitySchemas: List<EntitySchema>,
    migrationsDir: Path,
    description: String,
    manualMode: ManualMode,
) {
    val result = workflow.generateNextMigrationFile(entitySchemas, migrationsDir, description, manualMode)
    when (result) {
        is MigrationGenerationResult.NoChanges -> println("No schema changes detected.")
        is MigrationGenerationResult.Written -> {
            println("Generated migration: ${result.filePath}")
            println("  ${result.ops.size} auto-generated operation(s)")
            if (result.manual.isNotEmpty()) {
                println("  ${result.manual.size} manual operation(s) — see file header")
            }
        }
    }
}

/** Write the next migration file and verify that it brings the schema up to date. */
private fun runVerifyCommand(
    workflow: FlywayMigrationWorkflow,
    entitySchemas: List<EntitySchema>,
    migrationsDir: Path,
    description: String,
    manualMode: ManualMode,
) {
    val result = workflow.generateNextMigrationFile(
        entitySchemas,
        migrationsDir,
        description,
        manualMode,
        verify = true,
    )
    when (result) {
        is MigrationGenerationResult.NoChanges -> println("No schema changes detected.")
        is MigrationGenerationResult.Written -> {
            println("  ${result.ops.size} auto-generated operation(s)")
            if (result.manual.isNotEmpty()) {
                println("  ${result.manual.size} manual operation(s) — see file header")
            }
            when (result.verification) {
                VerificationOutcome.Verified ->
                    println("Generated and verified migration: ${result.filePath}")
                VerificationOutcome.SkippedManualOps -> throw FlywayCommandFailure(
                    "Generated migration: ${result.filePath}\n" +
                        "  Verification failed: manual ops require user-authored SQL " +
                        "before the migration can be verified",
                )
                VerificationOutcome.NotRequested ->
                    println("Generated migration: ${result.filePath}")
            }
        }
    }
}
