# Entity Validation

Entity validation rules enforce data model invariants, including simple
per-field constraints. They run after privacy checks (so unauthorized
users never see validation errors) and before the database write.

## Quick Example

```kotlin
object PostPolicy : EntityPolicy<Post, PostPolicyScope> {
    private val requireBodyForPublished = RequireBodyForPublished()

    override fun configure(scope: PostPolicyScope) = scope.run {
        privacy {
            create(RequireAuthToCreate())
            update(AllowAuthorUpdate())
            delete(AllowAuthorDelete())
        }
        validation {
            create(requireBodyForPublished)
            // An update checks the same rule against the row it would write.
            update(ValidationRule { context, item -> requireBodyForPublished.validate(context, item.candidate) })
            delete(CannotDeletePublishedPost())
        }
    }
}

class RequireBodyForPublished : ValidationRule<ReadOnlyEntClient, PostWriteCandidate> {
    override fun validate(
        context: ValidationRuleContext<ReadOnlyEntClient>,
        item: PostWriteCandidate,
    ): ValidationDecision =
        if (item.published && item.body.isNullOrBlank()) {
            ValidationDecision.Invalid("published posts must have a body", field = "body")
        } else {
            ValidationDecision.Valid
        }
}

class CannotDeletePublishedPost : ValidationRule<ReadOnlyEntClient, PostDeleteRuleInput> {
    override fun validate(
        context: ValidationRuleContext<ReadOnlyEntClient>,
        item: PostDeleteRuleInput,
    ): ValidationDecision =
        if (item.entity.published) {
            ValidationDecision.Invalid("cannot delete a published post")
        } else {
            ValidationDecision.Valid
        }
}
```

## Field Validation Rules

Use runtime property-reference helpers for simple field invariants. They return
ordinary `ValidationRule`s and register through the existing client policy DSL;
there are no schema validators or extra generated validation scopes.

```kotlin
import entkt.runtime.validation.ValidationRule
import entkt.runtime.validation.minLength
import entkt.runtime.validation.maxLength
import entkt.runtime.validation.matches
import entkt.runtime.validation.min
import entkt.runtime.validation.max

object UserPolicy : EntityPolicy<User, UserPolicyScope> {
    private val fieldRules = listOf(
        minLength(UserWriteCandidate::name, 2),
        maxLength(UserWriteCandidate::name, 64),
        matches(UserWriteCandidate::email, Regex(".+@.+")),
        min(UserWriteCandidate::age, 0),
        max(UserWriteCandidate::age, 150),
    )

    override fun configure(scope: UserPolicyScope) = scope.run {
        // Configure privacy here as appropriate for your application.
        validation {
            for (rule in fieldRules) {
                create(rule)
                // An update checks the same rule against the row it would write.
                update(ValidationRule { context, item -> rule.validate(context, item.candidate) })
            }
        }
    }
}

val client = EntClient(driver) {
    policies { users(UserPolicy) }
}
```

All helpers live in `entkt.runtime.validation`:

| Helper | Non-null value must satisfy |
|---|---|
| `minLength(property, min)` | Kotlin `String.length >= min` |
| `maxLength(property, max)` | Kotlin `String.length <= max` |
| `notEmpty(property)` | String is not empty; whitespace is allowed |
| `matches(property, regex)` | The entire string matches, with the supplied regex options |
| `min(property, min)` / `max(property, max)` | Inclusive numeric bound |
| `positive(property)` / `negative(property)` / `nonNegative(property)` | Numeric value is `> 0`, `< 0`, or `>= 0` |

The property reference provides the value type and Kotlin property name for
`ValidationViolation.field`; no string field name or cast is needed. String
rules reject numeric properties at compile time. Numeric bounds must have
the property's numeric type (for example, `min(Candidate::count, 1L)` for a
`Long`); integral comparisons do not convert values to `Double`. Lengths count
UTF-16 code units, just like Kotlin `String.length`, not Unicode code points.
Negative length bounds and non-finite numeric bounds fail at registration.
Floating-point `NaN` values fail numeric checks.

Null values pass these helpers. Nullability and missing required assignments
remain the responsibility of the generated structural checks. A non-null empty
string is still checked. The helpers do not trim, normalize, mutate candidates,
or query the database.

Rules run on final values after hooks and defaults, **after write privacy**.
They use the existing scalar/batch evaluation and violation aggregation. The
helpers take a write candidate, so they register for CREATE directly. An update
rule that applies one to `item.candidate`, as above, checks the full row the
update would write, including unchanged fields and assignment-free updates. Use
`requestedPatch` or `effectivePatch` in an update rule for changed-field-only
validation.

These checks are client configuration, not storage constraints. Clients that
do not register the policy do not enforce them; derived transaction clients
inherit the policy. They neither change column types nor emit `CHECK`
constraints. Use database constraints for invariants that must hold across
every writer. `throughLink` relationship helpers bypass the junction's policy;
use `throughEntity` and mutate the junction through its repository when its
writes require validation.

## Concepts

### ValidationDecision

Each rule returns one of two decisions:

| Decision | Meaning |
|----------|---------|
| `Valid` | This rule passes |
| `Invalid(message, field?, code?)` | This rule fails with a reason |

Unlike privacy rules, there is no `Continue` — every rule runs
regardless of prior results. All violations are collected and reported
together. A decision only counts when the rule returns it: the compiler
warns about an `Invalid(...)` that is built and not returned; see
[Dropped Results](operation-lifecycle.md#dropped-results).

```kotlin
sealed interface ValidationDecision {
    data object Valid : ValidationDecision
    data class Invalid(
        val message: String,
        val field: String? = null,
        val code: String? = null,
    ) : ValidationDecision
}
```

`field` identifies which field caused the violation (useful for
mapping errors to form inputs). `code` is a machine-readable
identifier for i18n or programmatic error handling. Both are optional.

### ValidationRule

A rule receives phase-shared context separately from one generated item.
It automatically adapts to batch evaluation by visiting items serially in
encounter order.

`Client` must implement the runtime `EntRuleClient` marker. Generated `ReadOnlyEntClient`
already does, so rule contexts retain their schema-specific read APIs.

```kotlin
import entkt.runtime.rule.EntRuleClient

class ValidationRuleContext<out Client : EntRuleClient>(
    val client: Client,
)

fun interface ValidationRule<in Client : EntRuleClient, in Item> :
    BatchValidationRule<Client, Item> {

    fun validate(
        context: ValidationRuleContext<Client>,
        item: Item,
    ): ValidationDecision

    override fun validateBatch(
        context: ValidationRuleContext<Client>,
        batch: RuleBatch<Item>,
    ): RuleDecisions<ValidationDecision> =
        batch.decideEach { validate(context, it) }
}
```

Each operation gets its own item type, shared by scalar and batch validators,
so rules are type-safe for the operation they guard.

A validator written inside `create(...)`, `update(...)` or `delete(...)` takes
its client and item types from that call, so
`ValidationRule { context, item -> ... }` needs no type arguments. A validator
declared anywhere else names both: a class in its supertype, as in the
[Quick Example](#quick-example), and a value on the constructor:

```kotlin
val titleIsRequired = ValidationRule<ReadOnlyEntClient, PostWriteCandidate> { _, candidate ->
    if (candidate.title.isBlank()) ValidationDecision.Invalid("title is required", field = "title")
    else ValidationDecision.Valid
}
```

### BatchValidationRule

Use `batchValidationRule` when one validator should see the complete ordered
phase list, commonly to replace per-item reads with one set-based lookup:

```kotlin
import entkt.runtime.validation.batchValidationRule
import entkt.runtime.rule.EntRuleClient
import entkt.runtime.rule.RuleBatch
import entkt.runtime.rule.RuleDecisions

interface BatchValidationRule<in Client : EntRuleClient, in Item> {
    fun validateBatch(
        context: ValidationRuleContext<Client>,
        batch: RuleBatch<Item>,
    ): RuleDecisions<ValidationDecision>
}

fun <Client : EntRuleClient, Item> batchValidationRule(
    block: (
        context: ValidationRuleContext<Client>,
        batch: RuleBatch<Item>,
    ) -> RuleDecisions<ValidationDecision>,
): BatchValidationRule<Client, Item>

val uniqueSlugs: BatchValidationRule<ReadOnlyEntClient, PostWriteCandidate> =
    batchValidationRule { context, batch ->
        val existingSlugs = loadExistingSlugs(
            context.client,
            batch.map { it.slug },
        )
        batch.decideEach { item ->
            if (item.slug in existingSlugs) {
                ValidationDecision.Invalid("slug already taken", field = "slug")
            } else {
                ValidationDecision.Valid
            }
        }
    }

validation {
    create(uniqueSlugs)
}
```

`RuleBatch` is an immutable, read-only `List`, so a validator can inspect,
group, or sort its items while preparing a set-based read. It must build its
result with `batch.decideEach { ... }` or
`batch.decideEachIndexed { index, item -> ... }`. Those methods return read-only
`RuleDecisions` tied to that exact batch and invoke the decision block in
encounter order. This works for ID-less CREATE candidates and preserves
distinct decisions for duplicate or equal items; `decideEachIndexed` supplies
the index within the current callback batch.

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
`EntBatchRuleContractException`, not an invalid decision. Java or unchecked
code that returns `null` instead of `RuleDecisions`, or returns a null/invalid
decision, receives the same contract error. Scalar and batch validators use
one vararg method per operation: `create`, `update`, and `delete`, with the
same names in Kotlin and Java. Scalar validators implement `BatchValidationRule`,
so both kinds share one registration method and one registration order. A
batch validator receives a singleton `RuleBatch` for a scalar mutation and is
not invoked for an empty phase.

Pass several batch validators with `create(firstBatchRule, secondBatchRule)`,
or spread a typed array with
`create(*batchRules)`. Scalar and batch validators can also share a single
call, such as `create(scalarRule, batchRule, anotherScalarRule)`. Rules are
appended in argument order. An empty call or array registers nothing. The
same applies to `update` and `delete`.

For an inline scalar validator, use `ValidationRule { context, item -> ... }`.
The registration method infers the client and item types:

```kotlin
create(ValidationRule { context, candidate ->
    ValidationDecision.Valid
})
```

Bare scalar lambdas are not accepted by the shared method. Existing scalar
validator objects and field-validation helpers work unchanged. In Java, assign
a scalar lambda to a typed `ValidationRule` variable before passing it to the
shared method; a bare Java lambda targets `BatchValidationRule`.

### EntValidationException

When one or more rules return `Invalid`, the save fails with
`MutationResult.Failed(EntValidationException)` containing all
violations:

```kotlin
class EntValidationException(
    val entityType: String,
    val operation: EntOperation,
    val violations: List<ValidationViolation>,  // non-empty
) : EntMutationException(MutationWriteState.NotPersisted, ...)

data class ValidationViolation(
    val message: String,
    val field: String? = null,
    val code: String? = null,
)
```

All violations are collected before the result is built, so API
consumers can display every problem at once rather than fixing them one
at a time. Each violation carries its `message`, optional `field`, and
optional `code` for programmatic access. The exception hardcodes
`writeState = NotPersisted` — validation always rejects before the
write — and `.getOrThrow()` throws it directly.

## Setting Up Validation

Validation rules are registered through the same `EntityPolicy` used
for privacy. The `validation { }` block sits alongside `privacy { }`:

```kotlin
object UserPolicy : EntityPolicy<User, UserPolicyScope> {
    override fun configure(scope: UserPolicyScope) = scope.run {
        privacy {
            // authorization rules
        }
        validation {
            create(UniqueEmail(), ValidEmailFormat())
            update(UniqueEmail(), ValidEmailFormat())
            delete(CannotDeleteWithOpenInvoices())
        }
    }
}

val client = EntClient(driver) {
    policies {
        users(UserPolicy)
        posts(PostPolicy)
    }
}
```

### Operations

The `validation { }` block exposes three methods:

- `create(vararg scalarRules)` or `create(batchRule)` — run before insert
- `update(vararg scalarRules)` or `update(batchRule)` — run before update
- `delete(vararg scalarRules)` or `delete(batchRule)` — run before delete

Register multiple batch rules with repeated calls. There are no
`createBatch`-style methods. There is no `load` validation — validation guards
writes, not reads.

## Rule Inputs

Every validator receives a shared `ValidationRuleContext` containing the
read-only `ReadOnlyEntClient`. Generated mutation rule inputs are shared with
privacy and contain only values that
differ per candidate. The write surface is not on that type,
so a validator that tries to create, update, or delete does not compile. One
phase constructs one rule context and passes that exact instance to every
validator. Inputs share their values without per-rule defensive copies and
must be treated as read-only, including all nested values.

Each operation has one item type, used by scalar and batch validators alike:

| Operation | Item type |
|-----------|-----------|
| CREATE | `PostWriteCandidate` |
| UPDATE | `PostUpdateRuleInput` |
| DELETE | `PostDeleteRuleInput` |

A scalar validator for an operation is a
`ValidationRule<ReadOnlyEntClient, Item>` and a batch validator is a
`BatchValidationRule<ReadOnlyEntClient, Item>`, with that operation's item type.

### CREATE: the write candidate itself

Scalar CREATE validators take `(context, candidate)`; batch validators receive
`RuleBatch<PostWriteCandidate>`. Access fields directly, such as
`candidate.title`. There is no CREATE input wrapper.

### UpdateRuleInput

```kotlin
typealias PostUpdateRuleInput =
    UpdateRuleInput<Post, PostUpdatePatch, PostWriteCandidate, PostEdgeChangesView>

// entkt.runtime.mutation
data class UpdateRuleInput<Entity, Patch, Candidate, EdgeChanges>(
    val before: Entity,           // current state of the entity (loaded by save())
    val requestedPatch: Patch,    // caller/hook intent — FieldPatch entries
    val effectivePatch: Patch,    // after framework update defaults
    val candidate: Candidate,     // full after-state = before + effectivePatch
    val edgeChanges: EdgeChanges, // per-edge intent + computed delta
)
```

`requestedPatch` and `effectivePatch` carry per-field `FieldPatch<T>` entries
(`Unset` or `Set(value)`). Validators that want to know *what changed* should
read the patches; validators that check invariants on the *full after-state*
should read `candidate`.

`edgeChanges` is the same per-entity aggregator that update privacy rules
receive — one `EdgeChanges<TargetIdType>` per `throughLink`
M2M edge, carrying both caller intent (`requestedSet?` / `requestedAdds` /
`requestedRemoves`) and the computed database delta (`added` / `removed`).
See [Privacy → UpdateRuleInput](06-privacy.md#updateruleinput)
for the field semantics. A typical validator pattern: reject `remove` calls
that name unknown / forbidden target ids by inspecting
`item.edgeChanges.tags.requestedRemoves` — the literal call log surfaces
the id even when the database effect is a no-op.

Drafts and before-hook setters reject null assignments to required fields
at compile time. Validators can treat
`FieldPatch.Set(value)` for required fields as having a non-null value
and `FieldPatch.Unset` as "not in this update".

### DeleteRuleInput

```kotlin
typealias PostDeleteRuleInput = DeleteRuleInput<Post, PostWriteCandidate>

// entkt.runtime.mutation
data class DeleteRuleInput<Entity, Candidate>(
    val entity: Entity,
    val candidate: Candidate,
)
```

Validation rule contexts do **not** include the caller's `ViewerContext`.
Privacy has already been enforced by the time validators run — validators are
viewer-agnostic. If a rule cares about who is performing the operation, it
belongs in privacy, not validation. They instead expose
`readViewerContext`, initialized by the framework as
`ViewerContext.privacyBypass_DANGEROUS("validation read")`, solely for
explicit reads through the shared read-only client.

The `ReadOnlyEntClient` in `ValidationRuleContext` is read-only and its
materializing reads bypass LOAD privacy when passed `context.readViewerContext`,
allowing invariant checks such as uniqueness and referential integrity to
inspect all relevant rows. Read interceptors still apply, and validation
performed inside `withTransaction` sees earlier writes from the same transaction.

`PrivacyRuleContext` exposes `ReadOnlyEntClient` and `viewerContext`
instead; nested terminals normally pass that caller context explicitly. Both
rule contexts expose the same stable client type. The context passed to a
terminal—not the client type—determines LOAD privacy. Generated queries expose
only entity terminals. Helpers that require bypassed
materialization should take an explicit `ViewerContext` and callers should pass
`context.readViewerContext`.
See [Privacy → Rule Inputs](06-privacy.md#rule-inputs).

### WriteCandidate

Validators reuse the same `WriteCandidate` data class generated for
privacy rules. It contains all non-ID fields and edge FK fields as read-only
properties (not deeply immutable values):

```kotlin
data class PostWriteCandidate(
    val title: String,
    val body: String?,
    val published: Boolean,
    val authorId: Int,
    val createdAt: Instant,
    val updatedAt: Instant,
)
```

Validators share prepared values with privacy and other validation rules,
including arrays, typed JSON, patches, and relationship changes. Mutating any
of these can change later decisions or the pending database write after privacy
and earlier validation have already run. Validators must only inspect inputs
and return decisions; use before-hooks for transformations and make your own
copies for mutable scratch data. The one-time preparation boundary still
detaches caller-owned mutable values before rule evaluation.

## Evaluation Semantics

All rules for an operation run unconditionally. In a multi-item phase,
evaluation is rule-major: rule one receives every item in encounter order,
then rule two receives every item. `Invalid` decisions are retained by
original item position and appended in rule registration order. A scalar rule's
default adapter is invoked once per item; an explicit batch rule is invoked
once with the list. Rules are not run concurrently.

For a scalar mutation, every invalid result is collected into one
`EntValidationException` carried by `MutationResult.Failed`. For a bulk
mutation with several invalid items, the terminal reports the first invalid
item in encounter order and includes every violation collected for that item;
it does not return a partial-success or multi-item error payload. A thrown rule
exception stops the phase at that registered rule rather than becoming a
validation decision.

A `ViewerContext.PrivacyBypass` does **not** bypass validation. Validation
enforces data model invariants that apply regardless of who is performing the
operation. This differs from privacy, where a bypass context skips all checks.

## Execution Order

### Create

```
1. beforeSave and beforeCreate hooks
2. required inputs, defaults, and storage-shape checks
3. CREATE privacy
4. CREATE entity validation
5. persistence
6. afterCreate hooks
7. LOAD privacy on the returned entity (saveAndLoad() only)
```

### Update

```
1. current-entity load (absent target → Failed(EntTargetAbsentException))
2. beforeSave and beforeUpdate hooks
3. update defaults and storage-shape checks
4. UPDATE privacy
5. UPDATE entity validation
6. persistence
7. afterUpdate hooks
8. LOAD privacy on the returned entity (saveAndLoad() only)
```

An assignment-free update — an empty request, or one whose hooks removed
every requested change — is not an error: after the target is confirmed
to exist, UPDATE privacy and entity validation still run against the
unchanged candidate, persistence and `afterUpdate` are skipped, and the
save completes as `Success`.

### Delete

```
1. DELETE privacy
2. DELETE entity validation
3. beforeDelete hooks
4. deletion
5. afterDelete hooks
```

Only structural checks, such as missing required assignments and invalid
vector dimensions, run before privacy. All configured validation rules,
including field helpers, run after privacy to prevent domain and data-existence
leaks through validation errors (e.g. "slug already exists" or "recipient not found").

## Validators That Query

Validators can query without being blocked by LOAD privacy by explicitly
passing `context.readViewerContext`.

**Validators are read-only — by type, not by convention.** The context
exposes `ReadOnlyEntClient`, whose per-entity repos carry
`findById`, the full `query { }` DSL with `all` / `firstOrNull`, and the
generated index helpers — and nothing else.
These return the same `{Entity}Query` and `{Entity}Indexes` as the full
client's; see
[Queries In Privacy And Validation Rules](04-queries.md#queries-in-privacy-and-validation-rules).
That includes `forUpdate()`: a validator can lock the rows it checks when its
operation runs in a transaction.
`create`, `update`, `save`, the `delete*` family, edge mutators, and
`withTransaction` do not exist on it, so a validator that tries to
mutate fails to compile. Validators answer "is this state valid?", not
"make it valid" — mutating inside a validator would bypass the calling
operation's hooks, privacy, and validation ordering, which is why the
type leaves the write methods out rather than merely documenting the rule.
The type guards against accidents, not intent: the object is the operation's
own client, and a cast to `EntClient` gets the write methods back.

**Validators do not replace database constraints.** Validation runs
before the database write with no lock held, so queries like "is this
slug taken?" can race concurrent inserts. Use validators to produce
clear domain errors for the common case, but always back uniqueness,
foreign keys, and relationship integrity with database constraints
(`UNIQUE`, `REFERENCES`, etc.). The database constraint is the source
of truth; the validator improves the error message.

```kotlin
class UniqueSlug : ValidationRule<ReadOnlyEntClient, PostWriteCandidate> {
    override fun validate(
        context: ValidationRuleContext<ReadOnlyEntClient>,
        item: PostWriteCandidate,
    ): ValidationDecision {
        val existing = context.client.posts.query {
            where(Post.slug eq item.slug)
        }.firstOrNull(context.readViewerContext).getOrThrow()
        return if (existing != null) ValidationDecision.Invalid("slug already taken")
        else ValidationDecision.Valid
    }
}

class AuthorExists : ValidationRule<ReadOnlyEntClient, PostWriteCandidate> {
    override fun validate(
        context: ValidationRuleContext<ReadOnlyEntClient>,
        item: PostWriteCandidate,
    ): ValidationDecision {
        val author = context.client.users
            .findById(context.readViewerContext, item.authorId)
            .getOrThrow()
        return if (author == null) ValidationDecision.Invalid("author does not exist")
        else ValidationDecision.Valid
    }
}
```

A read failure inside a rule is fine to surface with `.getOrThrow()`:
the calling save's terminal captures the thrown exception as
`Failed(EntUnexpectedMutationException)`, preserving it as the cause.

Index helpers work too — they are query sugar and equally read-only:

```kotlin
class UniqueEmail : ValidationRule<ReadOnlyEntClient, UserWriteCandidate> {
    override fun validate(
        context: ValidationRuleContext<ReadOnlyEntClient>,
        item: UserWriteCandidate,
    ): ValidationDecision =
        if (context.client.users.indexes.email(item.email)
                .find(context.readViewerContext).getOrThrow() != null
        ) {
            ValidationDecision.Invalid("email already taken", field = "email")
        } else {
            ValidationDecision.Valid
        }
}
```

## Sharing Rules Across Operations

Each operation runs only the validators registered for it. A create validator
does not run on update or delete. When an update must enforce the same
invariant as a create, register an update rule that applies the create rule to
`item.candidate`, the full row the update would write:

```kotlin
val requireBodyForPublished = RequireBodyForPublished()

validation {
    create(requireBodyForPublished)
    update(ValidationRule { context, item -> requireBodyForPublished.validate(context, item.candidate) })
}
```

**Reuse a create rule this way only for pure candidate invariants** — rules
that inspect `candidate` fields without querying. A rule that checks uniqueness
or existence usually needs its own update rule, because the update context
differs from create (e.g. a uniqueness check must exclude the current entity's
own row):

```kotlin
validation {
    // Create would reject an unchanged slug on update, so update has its own rule.
    create(UniqueSlugOnCreate())
    update(UniqueSlugOnUpdate())  // excludes item.before.id
}
```

## Bulk Operations

`createMany` and `deleteMany` evaluate entity validation once per registered
rule over the complete candidate list. Their privacy phase finishes for every
candidate before entity validation begins, so a denial on a later item takes
precedence over a validation failure on an earlier item. Any invalid candidate
fails the operation before its target insert or delete statement. The database
work shares one transaction (the caller's, or an EntKt-owned transaction), and
a confirmed rollback leaves no committed subset.

## Generated Validation API

For each schema, entkt provides:

| Public type | Purpose |
|-------------|---------|
| `ValidationRuleContext<Client>` | Shared validation read client for one evaluation phase |
| `{Entity}WriteCandidate` | Shared writable-field values; direct input for CREATE privacy and validation rules |
| `{Entity}UpdateRuleInput` | Shared per-entity input for update privacy and validation rules |
| `{Entity}DeleteRuleInput` | Shared per-entity input for delete privacy and validation rules |
| `{Entity}ValidationScope` | DSL scope inside `validation { }` |
| `{Entity}ReadRepo` | Read-only interface of `{Entity}Repo`, the repo type validators see (`findById`, `query { }`, index helpers) |
| `ReadOnlyEntClient` | Read-only interface of every client, and the type of the client in validation and privacy rule contexts; each terminal requires an explicit `ViewerContext` (schema-set-level) |

The `{Entity}PolicyScope` gains a `validation { }` method alongside
the existing `privacy { }` method. The `{Entity}WriteCandidate` is
shared between privacy and validation inputs.

`ValidationRuleContext` exposes the read-only `ReadOnlyEntClient`.
Validators can use its `findById`, `query { ... }`, and indexed
query helpers, but cannot create, update, or delete entities.

## Relationship to Other Concepts

| Concept | Purpose | Runs | Bypassed by System? |
|---------|---------|------|---------------------|
| Structural checks | Required inputs and storage shape | Before privacy | No |
| Privacy | Authorization — who can perform the operation | Before validation | Yes |
| Entity validation (including field helpers) | Field, cross-field, and cross-entity invariants | After privacy | No |
| Hooks | Side effects (timestamps, logging, notifications) | Before validation + privacy (mutate), after write (react) | No |

## Examples

### Cross-field validation

```kotlin
class StartBeforeEnd : ValidationRule<ReadOnlyEntClient, EventWriteCandidate> {
    override fun validate(
        context: ValidationRuleContext<ReadOnlyEntClient>,
        item: EventWriteCandidate,
    ): ValidationDecision =
        if (item.startTime >= item.endTime) {
            ValidationDecision.Invalid("start time must be before end time")
        } else {
            ValidationDecision.Valid
        }
}
```

### State transition validation

```kotlin
class ValidStatusTransition : ValidationRule<ReadOnlyEntClient, OrderUpdateRuleInput> {
    private val allowed = mapOf(
        Status.PENDING to setOf(Status.CONFIRMED, Status.CANCELLED),
        Status.CONFIRMED to setOf(Status.SHIPPED, Status.CANCELLED),
        Status.SHIPPED to setOf(Status.DELIVERED),
    )

    override fun validate(
        context: ValidationRuleContext<ReadOnlyEntClient>,
        item: OrderUpdateRuleInput,
    ): ValidationDecision {
        val from = item.before.status
        val to = item.candidate.status
        if (from == to) return ValidationDecision.Valid
        val valid = allowed[from] ?: emptySet()
        return if (to in valid) ValidationDecision.Valid
        else ValidationDecision.Invalid("cannot transition from $from to $to")
    }
}
```

### Delete guard

```kotlin
class CannotDeleteWithOpenInvoices : ValidationRule<ReadOnlyEntClient, UserDeleteRuleInput> {
    override fun validate(
        context: ValidationRuleContext<ReadOnlyEntClient>,
        item: UserDeleteRuleInput,
    ): ValidationDecision {
        val openCount = context.client.invoices.query {
            where(Invoice.userId eq item.entity.id and (Invoice.status eq Status.OPEN))
        }.all(context.readViewerContext).getOrThrow().size
        return if (openCount > 0) {
            ValidationDecision.Invalid("user has $openCount open invoice(s)")
        } else {
            ValidationDecision.Valid
        }
    }
}
```
