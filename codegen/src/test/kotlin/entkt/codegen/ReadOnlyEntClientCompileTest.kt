@file:OptIn(org.jetbrains.kotlin.compiler.plugin.ExperimentalCompilerApi::class)

package entkt.codegen

import com.tschuchort.compiletesting.KotlinCompilation
import com.tschuchort.compiletesting.SourceFile
import entkt.codegen.fixtures.Car
import entkt.codegen.fixtures.User
import entkt.schema.EntSchema
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

/** Compile-time contract for the one read-only client shared by all rule contexts. */
class ReadOnlyEntClientCompileTest {

  private fun generatedSources(): List<SourceFile> {
    val car = Car()
    val user = User()
    EntSchema.resolveEdges(listOf(car, user))
    return EntGenerator("com.example.ent", TEST_VIEWER_TYPE)
      .generateFileSpecs(listOf(car, user))
      .toCompileTestSources()
  }

  @Test
  fun `one read-only helper accepts rule contexts and every client`() {
    val result = compileSources(
      generatedSources() + SourceFile.kotlin(
        "SharedReadClientSnippet.kt",
        """
        package com.example.app

        import com.example.ent.Car
        import com.example.ent.CarWriteCandidate
        import com.example.ent.EntClient
        import com.example.ent.ReadOnlyEntClient
        import com.example.ent.ReadWriteEntClient
        import com.example.auth.AppViewer
        import entkt.runtime.privacy.PrivacyDecision
        import entkt.runtime.privacy.PrivacyRule
        import entkt.runtime.privacy.PrivacyRuleContext
        import entkt.runtime.privacy.ViewerContext
        import entkt.runtime.rule.EntRuleClient
        import entkt.runtime.validation.ValidationDecision
        import entkt.runtime.validation.ValidationRule
        import entkt.runtime.validation.ValidationRuleContext

        fun <Client : EntRuleClient> clientFrom(context: PrivacyRuleContext<AppViewer, Client>): Client =
            context.client

        fun <Client : EntRuleClient> clientFrom(context: ValidationRuleContext<Client>): Client =
            context.client

        fun anyCarExists(client: ReadOnlyEntClient, viewerContext: ViewerContext<AppViewer>): Boolean =
            client.cars.query { }.firstOrNull(viewerContext).getOrThrow() != null

        fun fromApplication(client: EntClient, viewerContext: ViewerContext<AppViewer>): Boolean =
            anyCarExists(client, viewerContext)

        fun inTransaction(client: EntClient, viewerContext: ViewerContext<AppViewer>) =
            client.withTransaction { tx -> anyCarExists(tx, viewerContext) }

        // A hook state's client has this type.
        fun fromHook(client: ReadWriteEntClient, viewerContext: ViewerContext<AppViewer>): Boolean =
            anyCarExists(client, viewerContext)

        val validation = ValidationRule<ReadOnlyEntClient, CarWriteCandidate> { ctx, _ ->
            val client: ReadOnlyEntClient = clientFrom(ctx)
            anyCarExists(client, ctx.readViewerContext)
            ValidationDecision.Valid
        }
        val privacy = PrivacyRule<AppViewer, ReadOnlyEntClient, Car> { ctx, _ ->
            val client: ReadOnlyEntClient = clientFrom(ctx)
            anyCarExists(client, ctx.viewerContext)
            PrivacyDecision.Continue
        }
        """.trimIndent(),
      ),
    )

    assertEquals(
      KotlinCompilation.ExitCode.OK,
      result.exitCode,
      "Expected ReadOnlyEntClient to be shared by both contexts and every client, got:\n${result.messages}",
    )
  }

  @Test
  fun `rule client bounds reject unrelated types`() {
    val invalidTypes = mapOf(
      "Repository" to "GeneratedIdRepository<AppViewer, Car, Int, CarCreateDraft, CarUpdateDraft, CarQuery, Any>",
      "ExplicitRepository" to "ExplicitIdRepository<AppViewer, Car, Int, CarCreateDraft, CarUpdateDraft, CarQuery, Any>",
      "Operation" to "MutationOperation<Any, Unit, Unit>",
      "PrivacyEvaluator" to "PrivacyEvaluator<AppViewer, Any, Car>",
      "ValidationEvaluator" to "ValidationEvaluator<Any, Unit>",
      "PrivacyContext" to "PrivacyRuleContext<AppViewer, Any>",
      "ValidationContext" to "ValidationRuleContext<Any>",
      "PrivacyRule" to "BatchPrivacyRule<AppViewer, Any, Car>",
      "ValidationRule" to "BatchValidationRule<Any, Car>",
    )
    val probes = invalidTypes.map { (name, type) ->
      SourceFile.kotlin(
        "$name.kt",
        """
        @file:OptIn(entkt.query.EntktInternal::class)
        package com.example.app

        import com.example.ent.*
        import entkt.runtime.mutation.execution.MutationOperation
        import entkt.runtime.privacy.*
        import entkt.runtime.repository.*
        import entkt.runtime.validation.*

        fun accept$name(value: $type) {}
        """.trimIndent(),
      )
    }
    val result = compileSources(generatedSources() + probes)

    assertEquals(KotlinCompilation.ExitCode.COMPILATION_ERROR, result.exitCode, result.messages)
    for (name in invalidTypes.keys) {
      assertTrue(
        result.messages.lineSequence().any { it.contains("$name.kt:") && it.contains("EntRuleClient") },
        "Expected $name to reject the unmarked client, got:\n${result.messages}",
      )
    }
  }

  @Test
  fun `a rule that asks for the full client cannot be registered`() {
    val result = compileSources(
      generatedSources() + SourceFile.kotlin(
        "FullClientRuleSnippet.kt",
        """
        package com.example.app

        import com.example.ent.Car
        import com.example.ent.CarPolicyScope
        import com.example.ent.EntClient
        import com.example.auth.AppViewer
        import entkt.runtime.privacy.EntityPolicy
        import entkt.runtime.privacy.PrivacyDecision
        import entkt.runtime.privacy.PrivacyRule

        val fullClientRule = PrivacyRule<AppViewer, EntClient, Car> { _, _ -> PrivacyDecision.Continue }

        object CarPolicy : EntityPolicy<Car, CarPolicyScope> {
            override fun configure(scope: CarPolicyScope) = scope.run {
                privacy { load(fullClientRule) }
            }
        }
        """.trimIndent(),
      ),
    )

    assertEquals(KotlinCompilation.ExitCode.COMPILATION_ERROR, result.exitCode, result.messages)
    assertTrue(
      result.messages.lineSequence().any {
        it.contains("FullClientRuleSnippet.kt:") && it.contains("ReadOnlyEntClient")
      },
      "Expected the rule to be rejected where a ReadOnlyEntClient rule is required, got:\n${result.messages}",
    )
  }

  @Test
  fun `removed read-client names do not resolve`() {
    val result = compileSources(
      generatedSources() + SourceFile.kotlin(
        "RemovedReadClientsSnippet.kt",
        """
        package com.example.app

        import com.example.ent.EntPrivacyReadClient
        import com.example.ent.EntValidationReadClient
        import com.example.ent.EntReadClient

        val privacy: EntPrivacyReadClient? = null
        val validation: EntValidationReadClient? = null
        val shared: EntReadClient? = null
        """.trimIndent(),
      ),
    )

    assertNotEquals(KotlinCompilation.ExitCode.OK, result.exitCode)
    assertTrue(
      result.messages.contains("EntPrivacyReadClient") &&
        result.messages.contains("EntValidationReadClient") &&
        result.messages.contains("EntReadClient") &&
        result.messages.contains("Unresolved reference", ignoreCase = true),
      "Expected both removed posture types to be unresolved, got:\n${result.messages}",
    )
  }
}
