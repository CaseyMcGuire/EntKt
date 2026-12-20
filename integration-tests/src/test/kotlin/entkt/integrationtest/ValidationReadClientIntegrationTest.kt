package entkt.integrationtest

import entkt.integrationtest.ent.Article
import entkt.integrationtest.ent.ArticlePolicyScope
import entkt.integrationtest.ent.ArticleWriteCandidate
import entkt.integrationtest.ent.EntClient
import entkt.integrationtest.ent.EntClientConfig
import entkt.integrationtest.ent.ReadOnlyEntClient
import entkt.integrationtest.ent.User
import entkt.integrationtest.ent.UserPolicyScope
import entkt.integrationtest.ent.UserWriteCandidate
import entkt.integrationtest.support.PostgresTestBase
import entkt.runtime.privacy.EntityPolicy
import entkt.runtime.privacy.PrivacyRule
import entkt.runtime.privacy.ViewerContext
import entkt.runtime.privacy.PrivacyDecision
import entkt.runtime.query.QueryInterceptor
import entkt.runtime.query.requireLoaded
import entkt.runtime.result.EntPrivacyDeniedException
import entkt.runtime.result.EntValidationException
import entkt.runtime.result.MutationResult
import entkt.runtime.result.ReadResult
import entkt.runtime.result.TransactionResult
import entkt.runtime.validation.ValidationDecision
import entkt.runtime.validation.ValidationRule
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

// ---- Validation rules exercising the read-only validation client ----

/**
 * The canonical read-validator: uniqueness via the query DSL. The
 * explicit `ReadOnlyEntClient` type pins the context's client
 * property — this file stops compiling if contexts regress to the full
 * `EntClient` or another capability surface.
 */
private val UniqueEmailViaQuery = ValidationRule<ReadOnlyEntClient, UserWriteCandidate> { context, item ->
    val client: ReadOnlyEntClient = context.client
    val taken = client.users.query { where(User.email.eq(item.email)) }
        .firstOrNull(context.privacyBypassForReads)
        .getOrThrow() != null
    if (taken) ValidationDecision.Invalid("email already taken", field = "email")
    else ValidationDecision.Valid
}

/** Same invariant through the staged index helpers (unique `find()` terminal). */
private val UniqueEmailViaIndex = ValidationRule<ReadOnlyEntClient, UserWriteCandidate> { context, item ->
    if (context.client.users.indexes.email(item.email).find(context.privacyBypassForReads).getOrThrow() != null) {
        ValidationDecision.Invalid("email already taken", field = "email")
    } else {
        ValidationDecision.Valid
    }
}

/** Existence check via findById on a *different* entity's repo. */
private val AuthorMustExist = ValidationRule<ReadOnlyEntClient, ArticleWriteCandidate> { context, item ->
    if (context.client.users.findById(context.privacyBypassForReads, item.authorId).getOrThrow() == null) {
        ValidationDecision.Invalid("author does not exist", field = "authorId")
    } else {
        ValidationDecision.Valid
    }
}

/**
 * Invariant check across edges: the `loadAuthor()` eager load and the
 * `queryAuthor()` traversal both run under `context.privacyBypassForReads`,
 * so author rows LOAD privacy hides from the
 * caller are still visible to the invariant check.
 */
private val AuthorReachableViaEdges = ValidationRule<ReadOnlyEntClient, ArticleWriteCandidate> { context, item ->
    val prior = context.client.articles.query {
        where(Article.authorId eq item.authorId)
        loadAuthor()
    }.all(context.privacyBypassForReads).getOrThrow()
    val traversed = context.client.articles.query { where(Article.authorId eq item.authorId) }
        .queryAuthor().all(context.privacyBypassForReads).getOrThrow()
    if (prior.all { it.edges.author.requireLoaded() != null } && (prior.isEmpty() || traversed.isNotEmpty())) {
        ValidationDecision.Valid
    } else {
        ValidationDecision.Invalid("author graph unreadable", field = "authorId")
    }
}

// ---- Privacy rules ----

private val AllowAllUserLoads = PrivacyRule<TestViewer, ReadOnlyEntClient, User> { _, _ -> PrivacyDecision.Allow }
private val DenyAllUserLoads = PrivacyRule<TestViewer, ReadOnlyEntClient, User> { _, _ ->
    PrivacyDecision.Deny("users are locked down")
}
private val AllowAllArticleLoads = PrivacyRule<TestViewer, ReadOnlyEntClient, Article> { _, _ -> PrivacyDecision.Allow }
private val AllowAllArticleCreates = PrivacyRule<TestViewer, ReadOnlyEntClient, ArticleWriteCandidate> { _, _ ->
    PrivacyDecision.Allow
}

// ---- Policies ----

private object UniqueEmailViaQueryPolicy : EntityPolicy<User, UserPolicyScope> {
    override fun configure(scope: UserPolicyScope) = scope.run {
        privacy { load(AllowAllUserLoads) }
        validation { create(UniqueEmailViaQuery) }
    }
}

private object UniqueEmailViaIndexPolicy : EntityPolicy<User, UserPolicyScope> {
    override fun configure(scope: UserPolicyScope) = scope.run {
        privacy { load(AllowAllUserLoads) }
        validation { create(UniqueEmailViaIndex) }
    }
}

/** Users unreadable by application viewers — only bypass reads succeed. */
private object LockedDownUserPolicy : EntityPolicy<User, UserPolicyScope> {
    override fun configure(scope: UserPolicyScope) = scope.run {
        privacy { load(DenyAllUserLoads) }
    }
}

private object AuthorCheckedArticlePolicy : EntityPolicy<Article, ArticlePolicyScope> {
    override fun configure(scope: ArticlePolicyScope) = scope.run {
        privacy {
            load(AllowAllArticleLoads)
            create(AllowAllArticleCreates)
        }
        validation { create(AuthorMustExist) }
    }
}

private object EdgeCheckedArticlePolicy : EntityPolicy<Article, ArticlePolicyScope> {
    override fun configure(scope: ArticlePolicyScope) = scope.run {
        privacy {
            load(AllowAllArticleLoads)
            create(AllowAllArticleCreates)
        }
        validation { create(AuthorReachableViaEdges) }
    }
}

/**
 * End-to-end semantics of the stable `ReadOnlyEntClient`, used with
 * `context.privacyBypassForReads` (`PrivacyBypass("validation read")`): validator
 * reads work across the whole
 * read surface — including raw terminals, which skip LOAD privacy under every
 * context — run bypass-scoped for materialized reads, use the
 * transaction-scoped driver, and still pass through read interceptors.
 * A failed validator becomes
 * `MutationResult.Failed(EntValidationException)` at the mutation
 * terminal. The compile-time no-writes guarantee is pinned separately
 * in `codegen`'s `ValidationReadClientCompileTest`.
 */
class ValidationReadClientIntegrationTest : PostgresTestBase() {
    private val anonymousViewerContext = ViewerContext.AsViewer(TestViewer.Anonymous)

    private fun freshClient(config: EntClientConfig.() -> Unit): EntClient =
        EntClient(resetAndDriver(), config)

    // ---- Reads through the validation client ----

    @Test
    fun `privacy and validation rules receive the same stable read-only client`() {
        var privacyClient: ReadOnlyEntClient? = null
        var validationClient: ReadOnlyEntClient? = null
        val policy = object : EntityPolicy<User, UserPolicyScope> {
            override fun configure(scope: UserPolicyScope) = scope.run {
                privacy {
                    create(PrivacyRule { context, _ ->
                        privacyClient = context.client
                        PrivacyDecision.Allow
                    })
                }
                validation {
                    create(ValidationRule { context, _ ->
                        validationClient = context.client
                        ValidationDecision.Valid
                    })
                }
            }
        }
        val client = freshClient { policies { users(policy) } }
        val operationContext = ViewerContext.AsViewer(TestViewer.User("shared-read-client-test"))

        client.users.create { name = "Alice"; email = "alice@test.com" }
            .save(operationContext)
            .getOrThrow()

        assertNotNull(privacyClient)
        assertSame(privacyClient, validationClient)
    }

    @Test
    fun `uniqueness validator via the query DSL rejects duplicates and allows fresh emails`() {
        val client = freshClient {

            policies { users(UniqueEmailViaQueryPolicy) }
        }

        client.users.create { name = "Alice"; email = "alice@test.com" }.save(testViewerContext).getOrThrow()
        client.users.create { name = "Bob"; email = "bob@test.com" }.save(testViewerContext).getOrThrow()

        val failed = assertIs<MutationResult.Failed>(
            client.users.create { name = "Mallory"; email = "alice@test.com" }.save(testViewerContext),
        )
        val ex = assertIs<EntValidationException>(failed.exception)
        assertEquals("User", ex.entityType)
        assertEquals("email", ex.violations.single().field)
    }

    @Test
    fun `uniqueness validator via the index helper rejects duplicates`() {
        val client = freshClient {

            policies { users(UniqueEmailViaIndexPolicy) }
        }

        client.users.create { name = "Alice"; email = "alice@test.com" }.save(testViewerContext).getOrThrow()

        val failed = assertIs<MutationResult.Failed>(
            client.users.create { name = "Mallory"; email = "alice@test.com" }.save(testViewerContext),
        )
        val ex = assertIs<EntValidationException>(failed.exception)
        assertEquals("email", ex.violations.single().field)
    }

    // ---- Bypass privacy scoping ----

    @Test
    fun `validator reads bypass LOAD privacy that blocks the calling viewer`() {
        val client = freshClient {

            policies {
                users(LockedDownUserPolicy)
                articles(AuthorCheckedArticlePolicy)
            }
        }
        val author = run {
            val sys = client
            val testViewerContext = testBypassContext("seed")
            sys.users.create { name = "Alice"; email = "alice@test.com" }.saveAndLoad(testViewerContext).getOrThrow()
        }

        // The calling viewer cannot read users at all…
        val denied = assertIs<ReadResult.Failed>(client.users.findById(anonymousViewerContext, author.id))
        assertIs<EntPrivacyDeniedException>(denied.exception)

        // …but the validator's existence check runs bypass-scoped, so the
        // create is validated against real data rather than blocked by
        // LOAD privacy.
        val article = client.articles.create {
            title = "Validated"
            authorId = author.id
        }.saveAndLoad(anonymousViewerContext).getOrThrow()
        assertNotNull(article)

        val failed = assertIs<MutationResult.Failed>(
            client.articles.create {
                title = "Orphaned"
                authorId = author.id + 999_999L
            }.save(anonymousViewerContext),
        )
        val ex = assertIs<EntValidationException>(failed.exception)
        assertEquals("authorId", ex.violations.single().field)
    }

    @Test
    fun `validator eager loads and traversals bypass LOAD privacy`() {
        val client = freshClient {

            policies {
                users(LockedDownUserPolicy)
                articles(EdgeCheckedArticlePolicy)
            }
        }
        val author = run {
            val sys = client
            val testViewerContext = testBypassContext("seed")
            val alice = sys.users.create { name = "Alice"; email = "alice@test.com" }.saveAndLoad(testViewerContext).getOrThrow()
            sys.articles.create { title = "First"; authorId = alice.id }.save(testViewerContext).getOrThrow()
            alice
        }

        // The calling viewer cannot read users at all…
        val denied = assertIs<ReadResult.Failed>(client.users.findById(anonymousViewerContext, author.id))
        assertIs<EntPrivacyDeniedException>(denied.exception)

        // …but the validator's eager load and traversal for the second
        // create run under the fixed bypass context: the hidden author
        // row materializes on both edge paths and the invariant passes
        // instead of surfacing the caller's denial.
        val second = client.articles.create { title = "Second"; authorId = author.id }.saveAndLoad(anonymousViewerContext).getOrThrow()
        assertNotNull(second)
    }

    // ---- Transaction scoping ----

    @Test
    fun `validator reads inside a transaction see uncommitted writes`() {
        val client = freshClient {

            policies { users(UniqueEmailViaQueryPolicy) }
        }

        // The first create is uncommitted when the second one validates.
        // Only a transaction-scoped validation read can see it — a read on
        // the outer (non-tx) connection would miss the row, validation
        // would pass, and the DB unique constraint would surface a
        // driver-level failure instead of EntValidationException.
        val result = client.withTransaction { tx ->
            tx.users.create { name = "First"; email = "dup@test.com" }.save(testViewerContext).orRollback()
            tx.users.create { name = "Second"; email = "dup@test.com" }.save(testViewerContext).orRollback()
        }
        val failed = assertIs<TransactionResult.Failed>(result)
        assertIs<EntValidationException>(failed.exception)
    }

    // ---- Interceptor semantics ----

    @Test
    fun `read interceptors run for validator queries and observe the bypass context`() {
        val seenContexts = mutableListOf<ViewerContext<TestViewer>>()
        val recorder = QueryInterceptor<TestViewer, User> { _, context -> seenContexts.add(context.viewerContext) }

        val client = freshClient {

            policies { users(UniqueEmailViaQueryPolicy) }
            interceptors { users(recorder, "validation-read-recorder") }
        }

        client.users.create { name = "Alice"; email = "alice@test.com" }.save(testViewerContext).getOrThrow()

        // The validator's uniqueness query passed through the interceptor
        // chain with the validator's explicit privacyBypassForReads.
        assertTrue(
            seenContexts.any { it is ViewerContext.PrivacyBypass && it.reason == "validation read" },
            "Expected the validation read to run through the users interceptor " +
                "with the fixed PrivacyBypass(\"validation read\") context; saw: $seenContexts",
        )
    }
}
