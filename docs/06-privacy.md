# Privacy

Privacy rules control who can read, create, update, and delete entities.
Rules are declared per-entity via policies and enforced automatically by
the generated code. Every executing terminal receives a mandatory
`ViewerContext`; callers choose the viewer explicitly instead of configuring
ambient client state.

## Quick Example

```kotlin
object UserPolicy : EntityPolicy<User, UserPolicyScope> {
    // Privacy is fail-closed, so authenticated callers must be explicitly
    // allowed — a fallthrough Continue would deny.
    private val requireAuthenticated = ContextPrivacyRule<AppViewer, ReadOnlyEntClient> { context ->
        if (context.viewer.userId == null) PrivacyDecision.Deny("authentication required")
        else PrivacyDecision.Allow
    }

    override fun configure(scope: UserPolicyScope) = scope.run {
        privacy {
            load(
                // Users can see their own profile
                PrivacyRule { context, item ->
                    val viewerId = context.viewer.userId
                        ?: return@PrivacyRule PrivacyDecision.Continue
                    if (viewerId == item.id) PrivacyDecision.Allow
                    else PrivacyDecision.Continue
                },
            )
            // Each operation evaluates only the rules registered for it.
            create(requireAuthenticated)
            update(requireAuthenticated)
            delete(requireAuthenticated)
        }
    }
}

val client = EntClient(driver) {
    policies {
        users(UserPolicy)
    }
}

val viewerContext = ViewerContext.AsViewer(AppViewer(userId = currentUserId()))
val users = client.users.query().all(viewerContext).getOrThrow()
```

`AppViewer` is the application's own [viewer type](#viewer). Rules read it as
`context.viewer`.

## Concepts

### Viewer

A viewer is who an operation runs as. The application defines the type. The
runtime carries a viewer and never inspects, compares, or formats it.

```kotlin
package com.example.auth

data class AppViewer(
    val userId: UUID?, // null when unauthenticated
    val roles: Set<Role> = emptySet(),
)
```

Name the type once in the build. Generated code is bound to it:

```kotlin
entkt {
    packageName.set("com.example.ent")
    viewerType.set("com.example.auth.AppViewer")
}
```

`viewerType` is required. It is the fully qualified name of a public,
top-level, non-generic class or interface; nested and generic types are not
supported. Code generation uses only the name, so the type can live in the
module that compiles the generated sources or in anything that module depends
on. A wrong name surfaces as an unresolved reference when the generated sources
compile. When you run `GenerateMain` directly, the name is its third argument.

The type must be public because the generated API is public and exposes it. To
keep an implementation private, name a public interface and implement it with
an `internal` class. The type cannot share its simple name with a Kotlin
built-in such as `String`, `Any`, or `Map`; code generation rejects those
names, because importing the type would shadow the built-in in generated
sources.

Guidance for the type:

- Make it an immutable value decided once at the application boundary. One
  context instance is shared across a whole operation, including nested rule
  reads.
- Give it the facts your rules, hooks, and interceptors need, such as an ID,
  roles, or a tenant. They are then typed: `viewer.userId == post.authorId`
  compiles only when the two types are comparable.
- Choose how to represent an unauthenticated viewer: a nullable ID, a sealed
  hierarchy, or a dedicated object. The runtime has no "anonymous" value.
- With a nullable ID, resolve it before comparing it with a nullable column.
  `null == null` is true, so `viewer.userId == post.reviewerId` would allow an
  unauthenticated viewer on every post that has no reviewer.

### ViewerContext

`ViewerContext` is what a generated operation runs as: either a viewer, whose
access the privacy rules decide, or an explicit privacy bypass.
Every execution terminal requires it as its first argument. One logical
operation retains and shares that exact instance
across every privacy-consuming phase. For a read, that includes interceptors,
traversal and eager subqueries, and root/eager LOAD checks. For `createMany`,
CREATE privacy and returned LOAD privacy share one context; `deleteMany`
shares one across candidate interceptors and DELETE privacy. Clients, query
builders, and mutation builders do not store a current viewer, so one
long-lived client can safely execute operations for different viewers,
including concurrently when each operation uses its own builder.

```kotlin
sealed interface ViewerContext<out Viewer : Any> {
    data class AsViewer<out Viewer : Any>(val viewer: Viewer) : ViewerContext<Viewer>
    class PrivacyBypass(val reason: String) : ViewerContext<Nothing>  // built by privacyBypass_DANGEROUS
}
```

The type parameter is the application's viewer type. Generated code binds it
to the type named by `viewerType`, so generated terminals take
`ViewerContext<AppViewer>` and a context built for an unrelated type does not
compile. A `PrivacyBypass` is a `ViewerContext<Nothing>`, which every terminal
accepts.

Privacy rules never run for a bypass, so `PrivacyRuleContext.viewerContext` is
always an `AsViewer`, and `context.viewer` is its viewer. Hooks and query
interceptors do run for a bypass. They receive the context as it was supplied
and branch on the two cases:

```kotlin
when (val viewerContext = state.viewerContext) {
    is ViewerContext.AsViewer -> recordActor(viewerContext.viewer)
    is ViewerContext.PrivacyBypass -> recordTrustedOperation(viewerContext.reason)
}
```

### PrivacyDecision

Each rule returns one of three decisions:

| Decision | Meaning |
|----------|---------|
| `Allow` | Stop evaluation, permit the operation |
| `Continue` | Defer to the next rule |
| `Deny(reason)` | Stop evaluation, reject with a reason |

A decision only counts when the rule returns it. The compiler warns about a
`Deny(...)` that is built and not returned; see
[Dropped Results](operation-lifecycle.md#dropped-results).

### PrivacyRule

A rule receives phase-shared context separately from one generated item.
It is also a batch rule: the default adapter visits items serially in encounter
order.

`Client` must implement the runtime `EntRuleClient` marker. Generated `ReadOnlyEntClient`
already does, so rule contexts retain their schema-specific read APIs.
`Viewer` is the application's viewer type.

```kotlin
import entkt.runtime.rule.EntRuleClient

class PrivacyRuleContext<out Viewer : Any, out Client : EntRuleClient>(
    val viewerContext: ViewerContext.AsViewer<Viewer>,
    val client: Client,
) {
    val viewer: Viewer
}

fun interface PrivacyRule<in Viewer : Any, in Client : EntRuleClient, in Item> :
    BatchPrivacyRule<Viewer, Client, Item> {

    fun run(
        context: PrivacyRuleContext<Viewer, Client>,
        item: Item,
    ): PrivacyDecision

    override fun runBatch(
        context: PrivacyRuleContext<Viewer, Client>,
        batch: RuleBatch<Item>,
    ): RuleDecisions<PrivacyDecision> =
        batch.decideEach { run(context, it) }
}
```

Each operation gets its own item type (see [Rule Inputs](#rule-inputs)
below), so rules are type-safe for the operation they guard. The same item type
is used by scalar and batch rules.

A rule written inside `load(...)`, `create(...)`, `update(...)` or
`delete(...)` takes its viewer, client and item types from that call, so
`PrivacyRule { context, item -> ... }` needs no type arguments. A rule declared
anywhere else names all three:

```kotlin
// A rule kept in a value
val allowSelf = PrivacyRule<AppViewer, ReadOnlyEntClient, User> { context, user ->
    if (context.viewer.userId == user.id) PrivacyDecision.Allow
    else PrivacyDecision.Continue
}

// A rule class
class AllowSelf : PrivacyRule<AppViewer, ReadOnlyEntClient, User> {
    override fun run(
        context: PrivacyRuleContext<AppViewer, ReadOnlyEntClient>,
        item: User,
    ): PrivacyDecision =
        if (context.viewer.userId == item.id) PrivacyDecision.Allow
        else PrivacyDecision.Continue
}
```

An application with many such rules can declare one alias of its own that
covers every entity:

```kotlin
typealias AppPrivacyRule<Item> = PrivacyRule<AppViewer, ReadOnlyEntClient, Item>

val allowAllUsers = AppPrivacyRule<User> { _, _ -> PrivacyDecision.Allow }
```

### ContextPrivacyRule

Use `ContextPrivacyRule<Viewer, Client>` when a rule depends on the viewer or read client,
but not on an entity, candidate, or mutation input. A single rule can be registered
for multiple entities and operations without an `Item` generic or an unused parameter:

```kotlin
fun interface ContextPrivacyRule<in Viewer : Any, in Client : EntRuleClient> : PrivacyRule<Viewer, Client, Any?> {
    fun run(context: PrivacyRuleContext<Viewer, Client>): PrivacyDecision

    override fun run(context: PrivacyRuleContext<Viewer, Client>, item: Any?): PrivacyDecision =
        run(context)
}

class RequireAuthenticated : ContextPrivacyRule<AppViewer, ReadOnlyEntClient> {
    override fun run(context: PrivacyRuleContext<AppViewer, ReadOnlyEntClient>): PrivacyDecision =
        if (context.viewer.userId == null) {
            PrivacyDecision.Deny("Authentication required")
        } else {
            PrivacyDecision.Allow
        }
}

val authenticated = RequireAuthenticated()

// Inside a policy; the same instance can also be injected into other policies.
privacy {
    create(authenticated)
    update(authenticated)
    delete(authenticated)
}
```

`load(authenticated)` is supported too. Context-only, item-aware, and batch rules
share one vararg registration method and can be mixed in a single call:
`load(contextRule, scalarRule, batchRule)`. Multiple context-only rules and typed
arrays work too: `load(firstContextRule, secondContextRule)` or `load(*contextRules)`.
For an inline context-only rule, use `ContextPrivacyRule { context -> ... }`.

The runtime invokes a context-only rule **once per item that reaches it**, not once
per operation or batch. Duplicate items are evaluated separately, decisions are
not cached, and an empty phase invokes no rules. Each invocation receives the
current phase's viewer context and read client, including transaction-scoped clients.
Exceptions follow ordinary privacy-rule failure handling; explicit privacy bypass
skips context-only rules just as it skips other privacy rules.

`ContextPrivacyRule` is a specialized `PrivacyRule` with a context-only callback;
implementers only supply `run(context)`.
`allowIf` and `denyIf` still receive both context and item and retain their existing
Allow/Continue and Deny/Continue semantics. A context-only rule explicitly chooses
its own Allow, Deny, or Continue decision.

Rules are contravariant in the viewer. A rule written against an interface that
the viewer type implements registers in any policy, so a rule can state the one
capability it needs instead of the whole viewer type:

```kotlin
interface HasRoles {
    val roles: Set<Role>
}

data class AppViewer(val userId: UUID?, override val roles: Set<Role>) : HasRoles

class AllowAdmins : ContextPrivacyRule<HasRoles, EntRuleClient> {
    override fun run(context: PrivacyRuleContext<HasRoles, EntRuleClient>): PrivacyDecision =
        if (Role.ADMIN in context.viewer.roles) {
            PrivacyDecision.Allow
        } else {
            PrivacyDecision.Continue
        }
}
```

### BatchPrivacyRule

Use an explicit batch rule when one callback should inspect all items or
perform one set-based lookup:

```kotlin
import entkt.runtime.privacy.batchPrivacyRule
import entkt.runtime.rule.EntRuleClient
import entkt.runtime.rule.RuleBatch
import entkt.runtime.rule.RuleDecisions

interface BatchPrivacyRule<in Viewer : Any, in Client : EntRuleClient, in Item> {
    fun runBatch(
        context: PrivacyRuleContext<Viewer, Client>,
        batch: RuleBatch<Item>,
    ): RuleDecisions<PrivacyDecision>
}

fun <Viewer : Any, Client : EntRuleClient, Item> batchPrivacyRule(
    block: (
        context: PrivacyRuleContext<Viewer, Client>,
        batch: RuleBatch<Item>,
    ) -> RuleDecisions<PrivacyDecision>,
): BatchPrivacyRule<Viewer, Client, Item>

val allowReadablePosts: BatchPrivacyRule<AppViewer, ReadOnlyEntClient, Post> =
    batchPrivacyRule { context, batch ->
        val readableIds = loadReadablePostIds(
            client = context.client,
            viewer = context.viewer,
            postIds = batch.map { it.id },
        )
        batch.decideEach { item ->
            if (item.id in readableIds) PrivacyDecision.Allow
            else PrivacyDecision.Deny("post is not visible")
        }
    }

privacy {
    load(allowReadablePosts)
}
```

For a uniform decision across the supplied batch, use `batch.allowAll()` or
`batch.denyAll(reason)`:

```kotlin
import entkt.runtime.privacy.allowAll
import entkt.runtime.privacy.batchPrivacyRule
import entkt.runtime.privacy.denyAll

val requireAuthenticated: BatchPrivacyRule<AppViewer, ReadOnlyEntClient, Post> =
    batchPrivacyRule { context, batch ->
        if (context.viewer.userId == null) {
            batch.denyAll("authentication required")
        } else {
            batch.allowAll()
        }
    }
```

These helpers are equivalent to `batch.decideEach { PrivacyDecision.Allow }`
and `batch.decideEach { PrivacyDecision.Deny(reason) }`. They return read-only
decisions tied to the exact supplied batch, preserve duplicate entries, and
return empty decisions for an empty batch. When returned from a rule, both finalize
the supplied items; later rules do not evaluate them. Previously finalized items are not
part of the batch and are unaffected. The existing `load(allowAll)` stock rule
remains available; `batch.allowAll()` returns decisions, not a rule.

`RuleBatch` is an immutable, read-only `List`, so a rule can inspect, group, or
sort its items while preparing a set-based read. For item-specific decisions, use
`batch.decideEach { ... }` or
`batch.decideEachIndexed { index, item -> ... }`.
Those methods return read-only `RuleDecisions` tied to that exact batch and
invoke the decision block in encounter order. This works for ID-less CREATE
items and preserves distinct decisions for duplicate or equal items;
`decideEachIndexed` exposes a stable index within the current callback batch when
the item value alone is not a sufficient key. Later privacy rules receive
only still-unresolved items, so that index is not operation-global.

This removes the error-prone API that accepted an arbitrary positional list;
it does not prove that application code computed the semantically correct
decision. Use the item supplied to the `decideEach` block rather than consuming
a separately reordered decision iterator. `RuleDecisions` is readable as a
`List`, and `RuleBatch.from(items)` creates a copied batch for direct decision
tests. A complete generated-rule test must also supply the matching shared
context and read client. A rule decorator must transform delegated decisions with
`result.mapDecisions { ... }`; that operation preserves the delegated result's
batch identity, so a stale cached result remains rejectable. Do not copy a
delegated decision list back through the current batch. Decisions from a test
batch remain bound to it.

Returning decisions created by another batch is an operational
`EntBatchRuleContractException`, not a denial. Java or unchecked code that
returns `null` instead of `RuleDecisions`, or returns a null/invalid decision,
receives the same contract error. Context-only, scalar, and batch rules register
through one vararg method per operation: `load`, `create`, `update`, and `delete`, with the
same names in Kotlin and Java. All three kinds implement `BatchPrivacyRule`, so
they share one registration method and one registration order. A
batch rule receives a singleton `RuleBatch` for a scalar operation and is not
invoked for an empty phase.

Pass several batch rules with
`load(firstBatchRule, secondBatchRule)`, or spread a typed array with
`load(*batchRules)`. All three rule kinds can share a single call, such
as `load(contextRule, scalarRule, batchRule)`. Rules are appended in
argument order. An empty call or array registers nothing. The same applies
to `create`, `update`, and `delete`.

For an inline scalar rule, use `PrivacyRule { context, entity -> ... }`. The
registration method infers the viewer, client and item types:

```kotlin
load(PrivacyRule { context, entity ->
    PrivacyDecision.Allow
})
```

Bare scalar lambdas are not accepted by the shared method. Existing scalar
rule objects and helpers such as `allowIf` and `denyIf` work unchanged. In
Java, assign a scalar lambda to a typed `PrivacyRule` variable before passing
it to the shared method; a bare Java lambda targets `BatchPrivacyRule`.

**Stock rule — `allowAll`.** The runtime ships `allowAll`, a rule that
permits any operation on any entity. Because `PrivacyRule` is contravariant
in its viewer, client, and item types, the single value works in every slot on
every schema, so a public or trusted entity doesn't need its own
allow-everything rule:

```kotlin
import entkt.runtime.privacy.allowAll

privacy {
    load(allowAll)     // anyone can read
    create(allowAll)   // anyone can create
}
```

Under fail-closed privacy this is the explicit opt-in to "no restriction"
for an operation — use it deliberately.

### Conditional Rules — `allowIf` and `denyIf`

Use these runtime helpers when a Boolean condition is enough to decide whether
a rule should allow or deny. They return ordinary `PrivacyRule` values and work
with the existing `load`, `create`, `update`, and `delete` methods:

```kotlin
import entkt.runtime.privacy.allowIf
import entkt.runtime.privacy.denyIf

// Inside a User policy:
privacy {
    load(
        denyIf("Authentication required") { context, _ ->
            context.viewer.userId == null
        },
        allowIf { context, user ->
            context.viewer.userId == user.id
        },
    )
}
```

- `allowIf`: true returns `Allow`; false returns `Continue`, not `Deny`.
- `denyIf`: true returns `Deny` with the supplied reason; false returns
  `Continue`, not `Allow`.

The first decisive rule still wins. Put mandatory denial checks before any
rule that can allow access; an earlier `Allow` skips later checks. If every
condition falls through, access remains denied. In particular, a policy made
only of `denyIf` rules does not allow access when none match.

Conditions run once per reached item using the current rule context. They
inherit scalar rules' serial batch behavior; use `batchPrivacyRule` when you
need a shared lookup across items. Exceptions retain ordinary rule failure
handling and are not converted into privacy denials.

## Setting Up Privacy

### Supplying the Viewer Context

Construct the context at the application boundary and pass it directly to
every terminal that executes an entity operation:

```kotlin
val viewerContext = ViewerContext.AsViewer(AppViewer(userId = getCurrentUserId()))

client.posts.query { where(Post.published eq true) }
    .all(viewerContext)
    .getOrThrow()
client.posts.create { title = "Hello" }
    .save(viewerContext)
    .getOrThrow()
```

There is no default, provider, thread-local lookup, or client-scoping API, and
the runtime has no built-in anonymous viewer. For unauthenticated work, build
your type's unauthenticated value explicitly, such as
`ViewerContext.AsViewer(AppViewer(userId = null))`.
Builders and `withTransaction` remain contextless because they do not execute
an entity operation.

### Policies

Policies group rules for entity operations — both privacy and
[validation](07-validation.md). Implement `EntityPolicy` and register it
in the client config:

```kotlin
object PostPolicy : EntityPolicy<Post, PostPolicyScope> {
    override fun configure(scope: PostPolicyScope) = scope.run {
        privacy {
            load(/* rules */)
            create(/* rules */)
            update(/* rules */)
            delete(/* rules */)
        }
    }
}

val client = EntClient(driver) {
    policies {
        posts(PostPolicy)
    }
}
```

Each entity's `privacy { }` block exposes four methods matching the
four operations: `load()`, `create()`, `update()`, `delete()`. Each accepts a
vararg of context-only, scalar, and/or batch rules in any combination. Java uses
the same methods; no separate context-only registration is needed. In Java,
assign a context-only lambda to a `ContextPrivacyRule<Viewer, Client>` variable before
passing it to a registration method.

## Evaluation Semantics

Privacy is **fail-closed**. Every CRUD operation -- LOAD, CREATE, UPDATE,
DELETE -- requires an explicit `Allow` to proceed. Rules are evaluated in
order and the first non-`Continue` decision wins:

- an explicit `Allow` permits the operation,
- an explicit `Deny(reason)` rejects it,
- if every rule returns `Continue` -- **or the operation has no rules, or
  no policy is registered at all** -- the operation is **denied**.

This is allow-list semantics for all four operations: absent a matching
`Allow`, access is refused. An entity with no policy is fully locked down;
you opt into access explicitly.

```kotlin
load(
    // Users can see their own profile
    PrivacyRule { context, item ->
        val viewerId = context.viewer.userId
            ?: return@PrivacyRule PrivacyDecision.Continue
        if (viewerId == item.id) PrivacyDecision.Allow
        else PrivacyDecision.Continue
    },
    // Fallthrough: denied (implicit)
)
```

For a multi-item phase, evaluation is rule-major. The first rule receives all
active items in encounter order. Items it allows or denies are finalized; only
items that return `Continue` reach the next rule. Thus a later rule never sees
an item whose outcome is already known, and unresolved items after the final
rule are denied fail-closed. For each item, the first non-`Continue` decision
still wins. A scalar rule uses its adapter to run once per active item, while an
explicit batch rule is invoked once with that active list. Rules are not run
concurrently.

This ordering means an exception from a later item in an earlier registered
rule can surface before a denial that an earlier item would have received from
a later rule. Rules should not rely on cross-item side-effect ordering.

> **A `ViewerContext.PrivacyBypass` bypasses all privacy checks** at the framework
> level -- it is the escape hatch for trusted/internal operations (the required
> `reason` says why). You do not need (and cannot write) a rule for it. It is
> built only by `ViewerContext.privacyBypass_DANGEROUS(reason)` (below), whose
> loud name makes bypasses obvious in review.

LOAD privacy is enforced on every read terminal that materializes
entities. Denial is never thrown from the terminal — it is the read's
result:

- `repo.findById(viewerContext, id)` -- `Failed(EntPrivacyDeniedException(Root, ...))`
  when the row exists but is denied; `Success(null)` only for
  authoritative absence
- `query.all(viewerContext)` -- `ReadCollectionResult.Completed` retains each
  selected root's success or keyed privacy denial. Strict `getOrThrow()` throws
  an aggregate root-denial exception; `deniedAsNull()` preserves denied slots as nulls
- `query.firstOrNull(viewerContext)` -- `Failed(EntPrivacyDeniedException(Root, ...))`
  if the fetched row is denied; `Success(null)` only when no matching
  row exists
- Eager-loaded edges (`loadPosts()`, etc.) --
  `Failed(EntPrivacyDeniedException(SelectedEdgePath(steps), ...))` if any
  eagerly loaded entity is denied, unless that edge opts into
  `filterVisible()` (see
  [Queries → Eager Privacy](04-queries.md#eager-privacy-and-filtervisible))

Collection terminals pass the ordered materialized root list to LOAD rules as
one batch. Selected graphs are then loaded only for authorized roots, even if
other roots are denied. Required-edge or operational failures become an outer
`ReadCollectionResult.Failed`, without partially completed entries.
Each eager query does the same for its ordered, deduplicated targets
that remain in at least one parent's requested window, in effective target
order (the caller's ordering plus the framework's primary-key tie-breaker).
Strict loading projects the first eager denial after that batch evaluation;
`filterVisible()` removes every denied target from the relevant parent groups.
Nested eager loads repeat this contract once per logical edge step: the nested
batch holds the ordered distinct union of every parent group's retained
targets, never one batch per group.

`.getOrThrow()` throws the stored exception; `.visibleOrNull()` maps a
singular *root* denial to `Success(null)` for explicit
privacy-as-absence handling. An entity terminal supplied with
`ViewerContext.privacyBypass_DANGEROUS(reason)` skips LOAD privacy explicitly.

### Write operations (CREATE, UPDATE, DELETE)

Writes follow the same fail-closed rule as LOAD: a CREATE, UPDATE, or
DELETE proceeds only if a rule explicitly `Allow`s it. A common shape
denies one class of viewer and explicitly allows the rest:

```kotlin
create(
    PrivacyRule { context, _ ->
        if (context.viewer.userId == null) PrivacyDecision.Deny("login required")
        else PrivacyDecision.Allow   // explicit Allow — a Continue here would deny
    },
)
```

Write privacy is enforced before the database call. If denied, the save
returns `MutationResult.Failed(EntMutationPrivacyDeniedException)` with
`writeState = NotPersisted` — no mutation occurs.

## Operation Contexts

Every privacy rule receives one shared `PrivacyRuleContext` parameter.
Item-aware and batch rules also receive their item or item batch; context-only
rules receive just the context. Its `client` is typed
`ReadOnlyEntClient`: the read-only interface of the client the operation runs
on, which validation rules get too.
Rules normally pass the
**caller's** `context.viewerContext` when querying the graph to decide (ownership
walks, parent-visibility checks). Every row those reads **materialize** then
passes that viewer's LOAD privacy. The read client is stable and contextless:
it does not bind or validate a viewer context, and the context supplied to each
terminal determines the read's privacy behavior. Nested rule reads that should
retain the outer operation's viewer explicitly pass `context.viewerContext`,
preserving that exact instance. Privacy rules are trusted authorization code
and may deliberately supply another context, including an explicit
`ViewerContext.privacyBypass_DANGEROUS(reason)`. Writes, transactions, and
configuration are not on the `ReadOnlyEntClient` type, so a rule that tries to
write through `context.client` does not compile:

```kotlin
val author = context.client.users
    .findById(context.viewerContext, item.authorId)
    .getOrThrow()
```

The type keeps a rule from writing by accident; it is not a sandbox. The object
is the operation's own client, so a deliberate cast to `EntClient` reaches
everything that client has.

Rule repositories return the same `{Entity}Query` and `{Entity}Indexes` as the
full client's. A rule query can lock rows with `forUpdate()`, which needs a
transaction as it does everywhere else. See
[Queries In Privacy And Validation Rules](04-queries.md#queries-in-privacy-and-validation-rules).

Rule reads made with `context.viewerContext` evaluate LOAD privacy like any
other read: a rule loading a
row its viewer cannot see gets the denial
(`findById(context.viewerContext, id)` returns
`Failed(EntPrivacyDeniedException)`; chaining
`.visibleOrNull()` collapses that root denial to `Success(null)`),
never the row. Validation rules receive the same client and normally pass their framework-provided
`readViewerContext`, which is privacy-bypassing, so invariant checks can
materialize every row. The client type deliberately carries no privacy
posture: the `ViewerContext` supplied to each terminal determines that read's
behavior. Helpers accept `ReadOnlyEntClient` and should also take or document
the context they expect. Every client is a `ReadOnlyEntClient`, so application
code can call the same helper with its root client, with `tx` inside a
transaction, or with a hook state's `client`.

Generated clients do not expose privacy-skipping count, existence, or aggregate
terminals. Privacy rules that deliberately need storage-wide facts may supply
`ViewerContext.privacyBypass_DANGEROUS(reason)` to `findById`, `firstOrNull`, or
`all`, then calculate over the returned entity or collection in Kotlin. The
bypass is explicit at the operation boundary, and read interceptors still run.
Use `context.viewerContext` instead when the referenced entity's visibility
must participate in the decision.

LOAD privacy applies to returned entities, not related entities used only to
filter a query. That holds for both application queries and rule reads: a rule
that filters through `has { }` can be influenced by a related row its viewer
could not load directly. When that matters, load the related row explicitly
with `findById` or `firstOrNull` so its LOAD policy runs. See
[Privacy Limitations → Predicate-Based Inference](08-privacy-limitations.md#predicate-based-inference).

## Rule Inputs

Shared `viewerContext` and `client` values live on `PrivacyRuleContext`; generated
rule inputs contain only values that differ per entity or candidate. Mutation
privacy and validation share the same generated input type for each operation. One
phase constructs one rule context and passes that exact instance to every
reached rule. Rules share their input values without per-rule defensive copies;
LOAD receives entities and CREATE receives prepared write candidates directly.

Each operation has one item type, used by scalar and batch rules alike:

| Operation | Item type |
|-----------|-----------|
| LOAD | `User` |
| CREATE | `UserWriteCandidate` |
| UPDATE | `UserUpdateRuleInput` |
| DELETE | `UserDeleteRuleInput` |

A scalar rule for an operation is a
`PrivacyRule<AppViewer, ReadOnlyEntClient, Item>` and a batch rule is a
`BatchPrivacyRule<AppViewer, ReadOnlyEntClient, Item>`, with that operation's
item type.

### LOAD: the entity itself

Scalar LOAD rules take `(context, user)`; batch rules take `(context, batch)`
with a `RuleBatch<User>`. There is no generated LOAD input wrapper.

LOAD rules must treat the entity and all nested values as read-only. EntKt
does not defensively copy the entity, byte arrays, or typed JSON for each rule.
Scalar and batch rules share those values with later rules and the returned
result, including LOAD checks performed after a mutation.

This is a rule-author contract, not deep immutability enforced by Kotlin:
`val` does not prevent array writes or changes to mutable JSON collections.
Mutating an input can affect later decisions and the data returned to the
caller. Rules needing mutable scratch data must make their own copies.
`RuleBatch` still protects batch membership/order. Mutation preparation retains
its separate boundary for detaching caller-owned mutable values.

### CREATE: the write candidate itself

Scalar CREATE rules take `(context, candidate)`; batch rules receive
`RuleBatch<UserWriteCandidate>`. Access fields directly, such as
`candidate.email`. There is no CREATE input wrapper.

### UpdateRuleInput

```kotlin
typealias UserUpdateRuleInput =
    UpdateRuleInput<User, UserUpdatePatch, UserWriteCandidate, UserEdgeChangesView>

// entkt.runtime.mutation
data class UpdateRuleInput<Entity, Patch, Candidate, EdgeChanges>(
    val before: Entity,           // current state (loaded by save(viewerContext))
    val requestedPatch: Patch,    // caller/hook intent — FieldPatch entries
    val effectivePatch: Patch,    // after framework update defaults (e.g. updatedAt)
    val candidate: Candidate,     // full after-state = before + effectivePatch
    val edgeChanges: EdgeChanges, // per-edge intent + computed delta
)
```

`requestedPatch` and `effectivePatch` carry per-field `FieldPatch<T>` entries
(`Unset` or `Set(value)`). Use them when a rule needs to know *what changed*;
use `candidate` for the *full after-state* including unchanged fields. Compare
`requestedPatch` vs `effectivePatch` to distinguish caller intent from
framework-added defaults.

`edgeChanges` is a per-entity aggregator with one `EdgeChanges<TargetIdType>`
field per `throughLink` M2M edge on the schema. Each carries
`requestedSet?` / `requestedAdds` / `requestedRemoves` (caller intent —
deduplicated; `requestedAdds` and `requestedRemoves` are disjoint by
construction since the mutator rejects same-id mixed-direction at the
call site) and the computed database delta `added` / `removed` (after
diffing intent against the current junction rows). Schemas without
link-table M2M edges still get an empty `${Entity}EdgeChangesView`
so the item shape is uniform. Rule patterns:

- *Authorize the database effect:* read `edgeChanges.tags.added` and
  `edgeChanges.tags.removed` — the actual junction row inserts and deletes
  that will fire after this rule allows.
- *Reject intent regardless of effect:* read `edgeChanges.tags.requestedRemoves`
  — a `remove(unknownId)` shows up here even though `removed` may be empty.

See [Edges → Link-table M2M mutators](03-edges.md#link-table-m2m-mutators)
for the mutator API and [Hooks → Before-Update State](05-hooks.md#before-update-state)
for `state.pendingEdges` (the before-hook intent surface that the
`edgeChanges` delta is computed from).

Drafts and before-hook setters reject null assignments to required fields
at compile time. Rules can treat `FieldPatch.Set(value)` for required fields as
having a non-null value and `FieldPatch.Unset` as "not in this update".

### DeleteRuleInput

```kotlin
typealias UserDeleteRuleInput = DeleteRuleInput<User, UserWriteCandidate>

// entkt.runtime.mutation
data class DeleteRuleInput<Entity, Candidate>(
    val entity: Entity,        // the entity being deleted
    val candidate: Candidate,  // snapshot of its writable fields
)
```

### WriteCandidate

`WriteCandidate` is a data class containing all non-ID fields and edge
FK fields. It provides a uniform view of the data being written,
regardless of the operation type:

```kotlin
data class UserWriteCandidate(
    val name: String,
    val email: String,
    val age: Int?,
    val active: Boolean,
    val createdAt: Instant,
    val updatedAt: Instant,
)
```

Mutation privacy and validation share prepared values without per-rule copies,
including arrays, typed JSON, patches, and relationship changes. Treat every
input and nested value as read-only. Kotlin `val` does not enforce deep
immutability: mutating an array or JSON collection can affect later rules and
the pending database write, including values already checked by earlier rules.
Rules return decisions; use before-hooks for intended transformations and make
application-owned copies for mutable scratch data. Preparation still detaches
caller-owned mutable values before rule evaluation.

## Sharing Rules Across Operations

Each operation evaluates only the rules registered for it. A CREATE rule never
grants UPDATE or DELETE, and an operation with no rules is denied. When several
operations share a rule, register it for each one.

A rule that reads only the viewer or the client is a
[`ContextPrivacyRule`](#contextprivacyrule). One instance registers for every
operation:

```kotlin
privacy {
    create(authenticated)
    update(authenticated)
    delete(authenticated)
}
```

A rule that reads the row has a different item type for each operation. Put the
decision in an ordinary function and call it from one rule per operation:

```kotlin
fun decideAuthorWrite(viewer: AppViewer, authorId: UUID): PrivacyDecision =
    if (viewer.userId == authorId) PrivacyDecision.Allow
    else PrivacyDecision.Deny("only the author can write this post")

privacy {
    create(PrivacyRule { context, candidate -> decideAuthorWrite(context.viewer, candidate.authorId) })
    update(PrivacyRule { context, input -> decideAuthorWrite(context.viewer, input.before.authorId) })
    delete(PrivacyRule { context, input -> decideAuthorWrite(context.viewer, input.entity.authorId) })
}
```

UPDATE and DELETE inputs each carry a write `candidate`: the row an update
would write, or the row being deleted. A rule written for a CREATE candidate
can be applied to it:

```kotlin
update(PrivacyRule { context, input -> createRule.run(context, input.candidate) })
```

On UPDATE the candidate holds the values after the update. A rule that decides
by who owns the row should read `input.before`, as above. Applied to the
candidate, it would allow a caller who assigns the row to themselves in the
same update.

## Explicit Contexts

### `ViewerContext.privacyBypass_DANGEROUS`

Construct a context that bypasses privacy checks. This is the only way to build
one. The loud name and required `reason` make escape-hatch call sites obvious
and easy to grep for:

```kotlin
val bypass = ViewerContext.privacyBypass_DANGEROUS("migration backfill")
client.users.create { email = "admin@example.com" }.save(bypass).getOrThrow()
```

It bypasses only generated privacy checks (LOAD/CREATE/UPDATE/DELETE) — validation,
hooks, query interceptors, transactions, and database constraints still apply.

### Ordinary viewer changes

Use the same long-lived client and pass the intended context to each terminal:

```kotlin
val asAlice = ViewerContext.AsViewer(AppViewer(userId = aliceId))
val asBob = ViewerContext.AsViewer(AppViewer(userId = bobId))

client.users.query().all(asAlice).getOrThrow()
client.users.query().all(asBob).getOrThrow()
```

### Transactions

Rules and configuration are inherited by transaction clients. Context remains
operation-scoped, so every terminal supplies it explicitly and one transaction
may execute terminals for different viewers:

```kotlin
client.withTransaction { tx ->
    tx.users.create { name = "Alice"; email = "a@b.com" }.save(viewerContext).orRollback()
}.getOrThrow()
```

## Delete Privacy Behavior

Delete operations enforce DELETE privacy independently of LOAD privacy:

- `deleteById(viewerContext, id)` may delete an entity the viewer cannot load, but only
  when its DELETE rules allow the operation.
- `deleteMany(viewerContext, predicates)` evaluates DELETE privacy for every matching
  entity as one rule-major batch. A denial anywhere fails the whole call with
  `Failed(EntMutationPrivacyDeniedException)` before the delete statement, so
  no denied candidate is silently skipped.

`deleteMany` retains its supplied context before running candidate read interceptors,
then freezes the complete effective predicate list produced by the caller and
those interceptors. After DELETE privacy, validation, and `beforeDelete`, the
write combines the approved IDs with those same predicates. It does not rerun
interceptors. A row that stops matching before the write is not deleted or
counted; a row that starts matching after selection was never approved and is
also not deleted.

Generated queries have no count or aggregate terminals. Read entities with
`all(viewerContext)` and calculate in Kotlin; supply an explicit bypass context
only when the calculation intentionally includes rows the application viewer
cannot load.

## Limitations

Privacy evaluation remains synchronous and does not rewrite arbitrary callback
queries. A scalar rule that performs one read per item still produces N reads;
use an explicit batch rule and a set-based query when that matters. See
[Privacy Limitations](08-privacy-limitations.md) for aggregate read, filtering,
and pagination limitations.

## Error Handling

Denial is a typed exception carried by the operation's result, not a
throw from the terminal. A denied **read** is
`ReadResult.Failed(EntPrivacyDeniedException)`:

```kotlin
class EntPrivacyDeniedException(
    val origin: LoadDenialOrigin,       // Root, or SelectedEdgePath(steps) for a denied target
    val denials: List<PrivacyDenial>,   // non-empty; one entry per denied row, in query order
) : EntException(...), EntPrivacyFailure

data class PrivacyDenial(
    val entityType: String,   // e.g. "User"
    val entityKey: EntityKey, // the row's id field + value — no hydrated fields
    val reason: String,       // the rule-supplied reason
)
```

A denied **write** — whether the mutation itself is rejected pre-write
or `saveAndLoad(viewerContext)` cannot disclose the returned entity — is
`MutationResult.Failed(EntMutationPrivacyDeniedException)`. Its
`operation` names the privacy decision that denied (`CREATE`, `UPDATE`,
`DELETE`, or `LOAD` for returned-entity disclosure) and its
`writeState` independently records the database effect: pre-write
rejection is always `NotPersisted`, while a disclosure denial after a
successful write reports the real state (possibly `Committed` — the
write is not rolled back because its result could not be shown).

Both exception types implement the sealed `EntPrivacyFailure` marker.
Trusted application boundaries can therefore apply one non-disclosure
policy with `exception is EntPrivacyFailure` while retaining each
exception's read- or mutation-specific payload. The marker means an
EntKt privacy rule returned a denial decision; exceptions thrown by
privacy-rule application code remain unexpected operational failures
and do not implement it.

All read terminals (`all(viewerContext)`, `firstOrNull(viewerContext)`,
`findById(viewerContext, id)`) and all
write operations (`create`, `update`, `delete`) surface denial this
way. Unreadable entities never silently disappear from results — callers
handle failures explicitly
(exhaustive `when`, or `.getOrThrow()` to rethrow), opt into
privacy-as-absence for singular reads with `.visibleOrNull()`, preserve denied
collection slots with `.deniedAsNull()`, or
ensure their queries only match entities the viewer is allowed to see.

The denial payloads — entity keys and rule-supplied reasons — are
trusted diagnostic data. A `Failed` denial proves more than
`Success(null)` (some selected row existed), so application boundaries
must not pass that distinction, the keys, or the reasons to untrusted
clients without an explicit mapping.

## Application Boundary Handling

HTTP, GraphQL, RPC, and job-runner boundaries choose their own response
formats, but they must preserve EntKt's distinction between absence, denial,
operational failure, and an uncertain write outcome. In particular, do not
recursively unwrap EntKt exceptions before checking whether a transaction may
have committed.

### Singular reads: opt into nondisclosure

When a missing and an invisible entity should be indistinguishable, apply
`visibleOrNull()` before projecting the result:

```kotlin
fun findNote(id: Long): Note? =
    client.notes
        .findById(viewerContext, id)
        .visibleOrNull()
        .getOrThrow()
```

`visibleOrNull()` converts only
`Failed(EntPrivacyDeniedException(LoadDenialOrigin.Root, ...))` to
`Success(null)`. It does not swallow operational failures, ordinary exceptions
thrown by privacy-rule code, or eager-edge privacy failures. It performs no
additional query or privacy evaluation.

### Collections: strict values or explicit null slots

`all()` returns `ReadCollectionResult<T>`. Its `getOrThrow()` remains strict:
any failed entry throws, aggregating root denials in encounter order. To keep
the visible rows while preserving denied positions, opt into `deniedAsNull()`:

```kotlin
import entkt.runtime.result.deniedAsNull

fun notesForUser(userId: Long): List<Note?> =
    client.notes.query {
        where(Note.userId eq userId)
    }.all(viewerContext).deniedAsNull().getOrThrow()
```

The projection preserves order and length and performs no I/O or rule evaluation.
It never filters, scans for replacements, or refills a page. An outer `Failed`
remains failed, including rule-thrown exceptions and required selected-edge
denials; `getOrThrow()` still throws those failures.

For per-root diagnostics, match `Completed` and call its non-throwing `entities()`
accessor, which returns `List<ReadResult<T>>` unchanged. Match outer `Failed`
separately: a whole-query failure has no entity-result list.

Null slots reveal that hidden rows exist and where they occur. Only use this
representation at an application boundary that explicitly permits that disclosure.
Selected edges of authorized roots are loaded even when another root is denied;
strict projection afterward cannot restore the previous short-circuit behavior.
`filterVisible()` remains a separate opt-in for one eagerly loaded edge, not roots.

### Direct mutations: interpret `writeState`

A direct mutation failure remains ordinarily catchable:

```kotlin
try {
    client.notes.update(id) {
        title = newTitle
    }.saveAndLoad(viewerContext).getOrThrow()
} catch (e: EntMutationPrivacyDeniedException) {
    // Choose the boundary response using both the denial and e.writeState.
}
```

The exception type explains why the terminal failed; `writeState` explains
what EntKt knows about persistence:

| `MutationWriteState` | Boundary meaning |
|----------------------|------------------|
| `NotPersisted` | No write survived. It may be treated as an ordinary rejection, though retrying the same deterministic denial will not make it succeed. |
| `TransactionPending` | The mutation belonged to an enclosing transaction. Resolve that transaction before choosing the external response. |
| `Committed` | The write happened even though later work, such as returned-entity LOAD disclosure, failed. Do not present it as an unperformed write or blindly retry it. |
| `PersistenceUnknown` | EntKt cannot establish whether persistence happened. Reconcile or use a deliberately idempotent retry strategy. |

For example, `saveAndLoad(viewerContext)` can commit its write and then fail LOAD privacy for
the returned entity. Mapping every `EntMutationPrivacyDeniedException` to a
normal not-found response without considering `writeState` can cause a caller
to repeat a write that already happened.

`createMany(viewerContext, ...)` always has this returned-disclosure phase because its success
value is the entity list. An EntKt-owned transaction attempts commit after a
returned-LOAD denial or ordinary rule failure; only a confirmed commit reports
`Committed`. If disclosure work aborts the database transaction, a confirmed
rollback reports `NotPersisted`, while an uncertain boundary reports
`PersistenceUnknown`. Inside a caller-owned transaction the failure is
`TransactionPending` and marks that transaction rollback-only. CREATE privacy
and returned LOAD privacy use the same supplied context instance, but they remain
distinct authorization phases.

### Transactions: uncertainty is not a normal rejection

`TransactionResult.getOrThrow()` deliberately has two failure shapes:

```text
NotCommitted  -> rethrow the exact stored exception
OutcomeUnknown -> throw EntTransactionOutcomeUnknownException
```

A boundary should handle transaction uncertainty before ordinary typed
failures and must not unwrap it into validation, privacy, or not-found:

```kotlin
try {
    val note = client.withTransaction { tx ->
        val note = tx.notes.create {
            userId = currentUserId
            content = input.content
        }.saveAndLoad(viewerContext).orRollback()

        tx.noteAssets.create {
            noteId = note.id
            assetId = input.assetId
        }.save(viewerContext).orRollback()

        note
    }.getOrThrow()

    CreateNoteSuccess(note)
} catch (e: EntTransactionOutcomeUnknownException) {
    log.error("Create-note transaction outcome is unknown", e)
    UnexpectedError("The operation outcome could not be confirmed")
} catch (e: EntMutationPrivacyDeniedException) {
    NotFoundError("Not found")
} catch (e: EntValidationException) {
    ValidationError(e.violations.first().message)
} catch (e: NotFoundException) {
    NotFoundError(e.message ?: "Not found")
}
```

With `NotCommitted` (a confirmed rollback or recognized definitive commit rejection),
the stored exception can be classified for the managed transaction.
`EntTransactionOutcomeUnknownException`, by contrast,
means that transaction may have committed. Its `exception` and `cause` retain
the underlying failure for diagnostics, not normalization into an ordinary
client error. Do not blindly retry unless the complete operation—including
external side effects—is deliberately idempotent.

`NotCommitted` describes only the managed transaction. EntKt rejects use of
that transaction's captured root client before callbacks or database I/O, but
writes made through a different root driver, another database connection, or
an external service remain outside the guarantee and may already have
completed.

## Generated Privacy API

For each schema with a policy, entkt provides:

| Public type | Purpose |
|-------------|---------|
| `{Entity}WriteCandidate` | Shared writable-field values; direct input for CREATE privacy and validation rules |
| `PrivacyRuleContext<Viewer, Client>` | Shared supplied `viewerContext` and stable privacy read client |
| `ContextPrivacyRule<Viewer, Client>` | Reusable runtime rule that only receives the shared context, with no item type |
| `{Entity}` | Direct input for scalar LOAD rules and each item in batch LOAD rules |
| `{Entity}UpdateRuleInput` | Shared per-entity input for UPDATE privacy and validation rules |
| `{Entity}DeleteRuleInput` | Shared per-entity input for DELETE privacy and validation rules |
| `{Entity}PrivacyScope` | DSL scope inside `privacy { }` |
| `{Entity}PolicyScope` | Outer scope for `EntityPolicy.configure` (exposes `privacy {}` and `validation {}`) |
| `ReadOnlyEntClient` | Read-only interface of every client, and the type of the client in privacy and validation rule contexts; each terminal requires an explicit `ViewerContext` (schema-set-level) |
