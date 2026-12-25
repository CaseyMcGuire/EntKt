@file:OptIn(org.jetbrains.kotlin.compiler.plugin.ExperimentalCompilerApi::class)

package entkt.codegen

import com.squareup.kotlinpoet.ClassName
import com.squareup.kotlinpoet.FileSpec
import com.tschuchort.compiletesting.JvmCompilationResult
import com.tschuchort.compiletesting.KotlinCompilation
import com.tschuchort.compiletesting.SourceFile
import entkt.codegen.metadata.EntityGenerationSpec
import entkt.codegen.mutation.UpdateCallbacksGenerator
import entkt.codegen.mutation.UpdateDraftGenerator
import entkt.schema.EntSchema
import java.io.OutputStream

/** The `viewerType` option these tests generate code with. */
internal const val TEST_VIEWER_TYPE = "com.example.auth.AppViewer"

/** [TEST_VIEWER_TYPE] as the class name the per-file generators take. */
internal val TEST_VIEWER = ClassName("com.example.auth", "AppViewer")

/** The source of a schema's generated update draft file, followed by that of its update callbacks file. */
internal fun generateUpdateDraftAndCallbacksSource(schema: EntSchema): String {
    val entitySpec = EntityGenerationSpec.from(schema)
    val draftFile = UpdateDraftGenerator("com.example.ent").generateFileSpec(entitySpec)
    val callbacksFile = UpdateCallbacksGenerator("com.example.ent", TEST_VIEWER).generateFileSpec(entitySpec)

    return draftFile.toString() + callbacksFile.toString()
}

/** The application's declaration of [TEST_VIEWER_TYPE]. Generated sources do not compile without it. */
internal val testViewerSource: SourceFile = SourceFile.kotlin(
    "AppViewer.kt",
    """
    package com.example.auth

    import java.util.UUID

    /** `userId` is null for an unauthenticated viewer. */
    data class AppViewer(val userId: UUID?)
    """.trimIndent(),
)

/** The generated files as sources the compile tests can compile. */
internal fun List<FileSpec>.toCompileTestSources(): List<SourceFile> =
    map { fileSpec -> SourceFile.kotlin("${fileSpec.name}.kt", fileSpec.toString()) }

/** Compiles [sources] together with [testViewerSource], the viewer type generated code is bound to. */
internal fun compileSources(sources: List<SourceFile>): JvmCompilationResult =
    KotlinCompilation().apply {
        this.sources = sources + testViewerSource
        // Generated code references the runtime and test-defined types.
        inheritClassPath = true
        // kctfork's compiler can lag behind the compiler used to build that classpath.
        kotlincArguments = listOf("-Xskip-metadata-version-check")
        jvmTarget = "17"
        messageOutputStream = OutputStream.nullOutputStream()
    }.compile()
