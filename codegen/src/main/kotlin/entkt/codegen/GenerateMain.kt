package entkt.codegen

import entkt.codegen.validation.SchemaValidationResult
import java.io.File
import java.nio.file.Path
import kotlin.system.exitProcess

/**
 * Entry point of code generation. It finds the schema classes on the classpath, validates them
 * with [SchemaInspector.validate] and generates the code.
 *
 * ```kotlin
 * tasks.register<JavaExec>("generateEntkt") {
 *     classpath = yourSchemaClasspath
 *     mainClass.set("entkt.codegen.GenerateMainKt")
 *     args(packageName, outputDir, viewerType)   // optionally followed by jsonMapper
 * }
 * ```
 *
 * Args: [packageName] [outputDir] [viewerType] [jsonMapper] [generateEntExplorer]
 *
 * - [viewerType] is the fully qualified name of the application's viewer type: a public,
 *   top-level class or interface without type parameters. A wrong name shows up as an unresolved
 *   reference when the generated code compiles. A name of a Kotlin built-in such as `String` is
 *   rejected.
 * - [jsonMapper], by default `kotlinx`, is the JSON mapper id: `kotlinx`, `jackson` or a
 *   third-party codec's. An unknown id is accepted here; the driver rejects a wrong one at startup.
 */
fun main(args: Array<String>) {
  require(args.size >= 3) {
    "Usage: GenerateMain <packageName> <outputDir> <viewerType> [jsonMapper] [generateEntExplorer]\n" +
      "viewerType is required: the fully qualified name of the application's viewer type, " +
      "such as com.example.auth.AppViewer"
  }
  val packageName = args[0]
  val outputDir = Path.of(args[1])
  val viewerType = args[2]
  val jsonMapper = args.getOrNull(3) ?: entkt.runtime.driver.JsonMapperIds.KOTLINX
  // arg 5 (optional, default false): generate the Ent Explorer adapters and registry.
  val generateEntExplorer = args.getOrNull(4)?.toBooleanStrictOrNull() ?: false

  val generator = try {
    EntGenerator(packageName, viewerType, jsonMapper, generateEntExplorer)
  } catch (e: IllegalArgumentException) {
    System.err.println("Invalid code generation options:")
    System.err.println("  - ${e.message ?: e}")
    exitProcess(1)
  }

  val classpath = System.getProperty("java.class.path")
    .split(File.pathSeparator)
    .map { File(it) }
  val schemas = try {
    SchemaCollector(classpath).collectSchemas()
  } catch (e: Exception) {
    System.err.println("Schema collection failed:")
    System.err.println("  - ${e.message ?: e}")
    exitProcess(1)
  }
  if (schemas.isEmpty()) {
    System.err.println("No EntSchema classes found on the classpath")
    exitProcess(1)
  }

  val validation = SchemaInspector.validate(schemas)
  if (validation is SchemaValidationResult.Invalid) {
    System.err.println("Schema validation failed:")
    for (reason in validation.reasons) {
      System.err.println("  - $reason")
    }
    exitProcess(1)
  }

  outputDir.toFile().deleteRecursively()
  outputDir.toFile().mkdirs()

  val fileSpecs = generator.generateFileSpecs(schemas)
  fileSpecs.forEach { it.writeTo(outputDir) }

  println("Generated ${fileSpecs.size} files for ${schemas.size} schemas")
  println("Output directory: ${outputDir.toAbsolutePath()}")
}
