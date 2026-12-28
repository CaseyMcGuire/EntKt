@file:OptIn(org.jetbrains.kotlin.compiler.plugin.ExperimentalCompilerApi::class)

package entkt.codegen

import com.squareup.kotlinpoet.ClassName
import com.squareup.kotlinpoet.FileSpec
import com.tschuchort.compiletesting.JvmCompilationResult
import com.tschuchort.compiletesting.KotlinCompilation
import com.tschuchort.compiletesting.SourceFile
import entkt.codegen.metadata.EntityGenerationSpec
import entkt.codegen.mutation.BeforeCreateStateGenerator
import entkt.codegen.mutation.BeforeSaveStateGenerator
import entkt.codegen.mutation.BeforeUpdateStateGenerator
import entkt.codegen.mutation.UpdateCallbacksGenerator
import entkt.codegen.mutation.UpdateDraftGenerator
import entkt.codegen.query.EdgeDescriptorGenerator
import entkt.codegen.query.EntityDescriptorGenerator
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

/** A schema's three generated hook-state files: before-save, before-create and before-update. */
internal fun generateHookStateFileSpecs(entitySpec: EntityGenerationSpec): List<FileSpec> = listOf(
    BeforeSaveStateGenerator("com.example.ent").generateFileSpec(entitySpec),
    BeforeCreateStateGenerator("com.example.ent", TEST_VIEWER).generateFileSpec(entitySpec),
    BeforeUpdateStateGenerator("com.example.ent", TEST_VIEWER).generateFileSpec(entitySpec),
)

/** A schema's generated entity descriptor file, followed by one file for each of its edge descriptors. */
internal fun generateDescriptorFileSpecs(entitySpec: EntityGenerationSpec): List<FileSpec> =
    listOf(EntityDescriptorGenerator("com.example.ent").generateFileSpec(entitySpec)) +
        EdgeDescriptorGenerator("com.example.ent").generateFileSpecs(entitySpec)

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
