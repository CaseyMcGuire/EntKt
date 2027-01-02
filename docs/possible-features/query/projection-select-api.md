# RFC: Projection / Select API

**Status** — Proposed. V1 refers to the first release of projections.

A profile directory needs a user's name and age. An account settings page
also needs their email. Both should be able to read the same entity, and
the same LOAD policy should be able to distinguish those requests.

Pass one to ten columns to `select(...)` **before** configuring the query.
V1 returns a typed row with one component per column, in selection order.
This works for ordinary reads and [locking reads](#locking-reads).
Existing LOAD rules see those columns in `context.requestedFields` and can
skip an expensive email check when the caller only wants a name and age.
EntKt still hydrates the full entity for those rules in v1. Existing
queries and policies retain their current behavior.

## Inline selection

```kotlin
val users = client.users.select(User.name, User.age).query {
  where(User.active eq true)
  orderBy(User.name.asc())
  limit(20)
}.all(viewerContext).getOrThrow()

for ([name, age] in users) {
  // name is String and age is Int?
}
```

The result is `List<Row2<String, Int?>>`. LOAD rules see exactly
`User.name` and `User.age` in `requestedFields`. The filter on
`User.active` does not add it to that set.

Destructure a single row when reading one user. Destructuring the list
itself would select rows by index.

```kotlin
val row = client.users.select(User.name, User.age).query {
  where(User.id eq userId)
}.firstOrNull(viewerContext).getOrThrow() ?: return

val [name, age] = row
val [nameAgain, ageAgain, email] = row  // Compile error. Row2 has no component3().
```

## Query contract

`select` accepts only column handles from the queried entity. IDs,
declared fields, generated foreign keys and typed JSON fields are
selectable. Each JSON field occupies one position.

`select(...)` returns an immutable `ProjectionSelection<Viewer, Entity, R>`
bound to the repository. `R` is the selected row type. Only a terminal
takes a `ViewerContext` and executes the read. The read-only client
supplied to rules exposes the same API.

### Building a projected query

| Receiver | Available operations | Result |
| --- | --- | --- |
| `ProjectionSelection<Viewer, Entity, R>` | `query()`, `query { … }` | A fresh `ProjectionQuery<Viewer, Entity, R>` |
| `ProjectionQueryScope<Entity>` inside a block | `where`, `orderBy`, `limit`, `offset` | Each call updates and returns the temporary scope |
| `ProjectionQuery<Viewer, Entity, R>` | `where`, `orderBy`, `limit`, `offset`, `configure { … }` | A new projected query with the same type and selection |
| `ProjectionQuery<Viewer, Entity, R>` | `forUpdate()` | `ForUpdateQuery<Viewer, R>` |
| `ForUpdateQuery<Viewer, R>` | `skipLocked()` | A new `ForUpdateQuery<Viewer, R>` that skips locked rows |

`query { … }` and `configure { … }` receive the same restricted scope.
Each `where` adds a predicate, which can include an edge predicate.
Each `orderBy` adds a sort key. A new limit or offset replaces the
previous value. Chaining preserves the original query, its client binding
and the selected column order.

The projected query and its locking wrapper have the same two terminals
and the same result types.

| Call | Result type for a row `R` |
| --- | --- |
| `.all(viewerContext)` | `ReadCollectionResult<R>` |
| `.all(viewerContext).getOrThrow()` | `List<R>` |
| `.firstOrNull(viewerContext)` | `ReadResult<R?>` |
| `.firstOrNull(viewerContext).getOrThrow()` | `R?` |

After `select`, v1 offers no eager loads, second selection, index helpers
or further `query{Edge}` traversal. Existing `client.users.indexes` helpers
continue to return entity queries or entity results. A traversal from an
entity query can [project its target](#relationships).

```kotlin
client.users.query { loadPosts() }                    // Full entities
client.users.select(User.name).query { loadPosts() }  // Compile error
client.users.query { loadPosts() }.select(User.name)  // Compile error
client.users.select(User.posts)                       // Compile error
```

Kotlin chooses the receiver before checking the block. Selecting first
keeps `loadPosts()` out of scope even inside a later `configure` block.

### Locking reads

V1 supports `forUpdate()` and `forUpdate().skipLocked()`. For example,
a queue worker can read up to ten available jobs inside a transaction.

```kotlin
client.withTransaction { tx ->
  val pending = tx.jobs.select(Job.id, Job.payload)
    .query()
    .where(Job.status eq JobStatus.PENDING)
    .orderBy(Job.id.asc())
    .configure { limit(10) }

  val waiting = pending.forUpdate()
  val available = waiting.skipLocked()
  val jobs: List<Row2<Long, String>> = available.all(viewerContext).orRollback()
  // Persist the claim for these jobs through tx before committing.
}.getOrThrow()
```

Finish configuration before `forUpdate()`. The wrapper exposes only
`all`, `firstOrNull` and `skipLocked`. Creating it performs no I/O.
`pending` remains a non-locking query. Calling `waiting.firstOrNull(viewerContext)`
can still wait for a lock and returns `ReadResult<Row2<Long, String>?>`.
All three queries request exactly `Job.id` and `Job.payload` for LOAD.

Preserve the existing [locking read](../../04-queries.md#locking-reads)
and [skip-locked](../../04-queries.md#skipping-locked-rows) contracts.

- **Transaction and driver checks.** The terminal requires an active
  transaction-bound client and `supportsQueryForUpdate`. Skipping also
  requires `supportsQuerySkipLocked`. Missing requirements return the
  terminal's `Failed` variant with `TransactionRequiredException` or
  `UnsupportedDriverCapabilityException` before interceptors or SQL.
  A root-client query cannot pick up a transaction implicitly. A
  transaction-bound query cannot run after that transaction ends.
  Never fall back to a weaker lock mode or silently disable skipping.
- **Lock target.** Lock whole root rows before LOAD, even if the selection
  omits the ID. On a traversal, only the final target rows are eligible
  for row locks. Source and junction rows stay unlocked. Keep native
  limit and offset behavior, including PostgreSQL's locks on rows skipped
  by `OFFSET`.
- **Skipping and denial.** `skipLocked()` omits rows whose row locks
  cannot be acquired immediately. Table-level locks can still cause waits.
  Skipped rows never reach LOAD. If all matches are skipped, `all` returns
  an empty list and `firstOrNull` returns null on success. A LOAD denial
  never triggers a replacement read. Acquired locks remain until commit
  or rollback, even after denial or conversion to null.

### Typed rows and selectors

Define `Row1` through `Row10` once in `entkt.runtime.query`. Each is a
regular Kotlin class in its own file with read-only properties named
`first` through `tenth`. Explicit `componentN()` operators expose exactly
the selected values. The [redaction mask](#redacting-sensitive-row-values)
stays private and there is no generated `copy()`. The runtime shares one
`select` overload per arity across schemas.

```kotlin
class Row2<out A, out B> internal constructor(
  val first: A,
  val second: B,
  private val redactionMask: Int,
) {
  operator fun component1(): A = first
  operator fun component2(): B = second

  override fun equals(other: Any?): Boolean =
    other is Row2<*, *> && first == other.first && second == other.second

  override fun hashCode(): Int {
    var hash = 2 // Start with the row's arity.
    hash = 31 * hash + first.hashCode()
    hash = 31 * hash + second.hashCode()
    return hash
  }

  override fun toString(): String = RowRenderer.render(redactionMask, first, second)
}

interface ProjectionSelector<Viewer : Any, Entity : Any> {
  fun <A, B> select(
    first: SelectableColumn<Entity, A>,
    second: SelectableColumn<Entity, B>,
  ): ProjectionSelection<Viewer, Entity, Row2<A, B>>
}
```

| Selection | Type of one row |
| --- | --- |
| `select(User.name)` | `Row1<String>` |
| `select(User.age, User.name)` | `Row2<Int?, String>` |
| `select(Post.id, Post.title, Post.authorId)` | `Row3<Long, String, UUID>` |
| `client.users.select(User.name, Post.title)` | Compile error |
| Zero or more than ten columns in `select` | Compile error |

The type of each position includes nullability. For a single nullable
column, a `Row1` whose `first` is `null` represents a matching row. A
successful `firstOrNull` returning `null` means the query returned no row.
With `skipLocked()`, that can happen even when matching rows exist.

Use square brackets for positional destructuring. Kotlin 2.5.0 supports
this syntax without a compiler flag. Brackets call `componentN()` in
selection order even when parentheses use name-based destructuring.

Kotlin checks column references, component types and the maximum number of
bindings. Callers can bind fewer components and choose any variable names.
Swapping two `String` columns can therefore silently swap their meaning.
Repeated columns retain their positions and contribute one entry to the
requested field set.

### Row equality and hashing

`Row1` through `Row10` override `equals()` and `hashCode()`. Two rows are
equal exactly when they have the same arity and corresponding values
compare equal with Kotlin's `==`. Hash the arity and those same values in
order, using zero for a null component.

Both operations include sensitive values and ignore the source entity,
column handles and redaction mask. Equal rows can therefore have different
`toString()` output. Each row retains its own mask.

Raw Kotlin arrays in JSON slots, such as `IntArray` or `Array<String>`,
use reference equality and the array object's `hashCode()`. Two reads
that decode distinct arrays with identical contents can print alike and
still occupy two entries in a `HashSet`. Rows that share the same array
reference compare equal when their other components match. For JSON
sequences that should compare by value, prefer `List<T>` when the elements
implement value equality. EntKt's `Bytes` and `PgVector` already compare
by content.

## Privacy behavior

Add a read-only `requestedFields: RequestedFields` property to
[`PrivacyRuleContext`](../../../runtime/src/main/kotlin/entkt/runtime/privacy/PrivacyRuleContext.kt).
Existing context-only, scalar and batch LOAD rules keep their signatures,
ordering and decision semantics. A rule that ignores the property behaves
as it does today.

### Access outside LOAD

Only LOAD rules can read `context.requestedFields`. During CREATE, UPDATE
or DELETE, the getter throws `IllegalStateException` immediately. Its
message must name the entity and operation, for example
`User UPDATE privacy cannot access requestedFields outside LOAD`.
Returning an empty selection could silently skip a required check.

If the exception escapes the write rule, the mutation fails before
persistence. The terminal returns `MutationResult.Failed` with an
`EntUnexpectedMutationException`, the original exception as its cause
and `MutationWriteState.NotPersisted`.

The rule's operation determines access. For example, an update followed
by `saveAndLoad()` runs UPDATE rules before writing and LOAD rules on the
returned entity. Only the latter receive the full field selection.

### Example policy

Suppose profiles are public and only an account owner can read their email.

```kotlin
privacy {
  load(
    denyIf("Email is private") { context, user ->
      val requestsEmail = User.email in context.requestedFields
      val isOwner = context.viewer.userId == user.id
      requestsEmail && !isOwner
    },
    allowAll,
  )
}
```

| Read | Requested fields | Owner | Other viewer |
| --- | --- | --- | --- |
| `select(User.name, User.age)` | `name`, `age` | Allow | Allow |
| `select(User.name, User.email)` | `name`, `email` | Allow | Deny |
| Full `User` read | All fields, including `email` | Allow | Deny |

**Skipping a check means `Continue`.** The first `Allow` or `Deny` ends
evaluation for that row. Place mandatory denial checks before any rule that
can allow access. If email requires ownership and salary requires HR access,
allowing an owner immediately would also allow a request for both fields.
Check both restrictions before granting access. An empty rule list or a
chain that only continues still denies.

A batch rule can avoid a lookup for the entire batch. For example, an
application rule can start its `runBatch` implementation with this guard.

```kotlin
if (User.email !in context.requestedFields) {
  return batch.decideEach { PrivacyDecision.Continue }
}
// Only now look up the viewer's permissions for these accounts.
```

This proposal gives application rules the information to make the decision.
EntKt does not infer which rules to skip, run a second field policy phase,
replace selected values or return part of a denied row.

### What counts as requested

- Every column passed to `select` counts, even when its value is null or
  the caller ignores that component. Selecting email and discarding it
  still requires permission to read email.
- Filtering, sorting, joining, internal decoding and reading a property
  inside a rule never add to the output field set.
- A full entity read requests every mapped field, including IDs, foreign
  keys and fields left unchanged by a write. This covers `findById`,
  eager targets, create and update `saveAndLoad()`, and `createMany()`.
  Writes that return no entity acquire no extra LOAD check.
- The field set belongs to one LOAD evaluation. All rules for that batch
  share it. A nested read through `context.client` derives its own set,
  even when it reuses the same `ViewerContext`. CREATE, UPDATE and DELETE
  checks retain their existing mutation inputs.
- `ViewerContext.privacyBypass_DANGEROUS(reason)` continues to skip privacy.
  Interceptors, the selected output shape and row redaction still apply.

### Column identity and membership

`PrivacyRuleContext` is parameterized by viewer and client. It has no
entity type parameter. Give it a dedicated, immutable membership API
with no `Set` supertype. Only a valid column of the current entity can
produce `false`.

```kotlin
interface RequestedFields {
  operator fun contains(column: SelectableColumn<*, *>): Boolean
}
```

Expose the column registry and an immutable `allRequestedFields: RequestedFields`
through [`EntityMapping`](../../../runtime/src/main/kotlin/entkt/runtime/entity/EntityMapping.kt).
Each generated [`EntityDescriptor`](../../../runtime/src/main/kotlin/entkt/runtime/entity/EntityDescriptor.kt)
implements that contract using the exact column instances from its
entity's companion object. Derive both the full and projected selections
from this registry. Even the full selection must validate a handle before
returning `true`.

Each entry pairs a handle with its field identity, value accessor and
sensitivity metadata. Resolve handles by reference identity (`===`).
SQL names and Kotlin type arguments cannot establish ownership at runtime.
This requires no owner argument on column constructors.

For a `User` read selecting only `User.name`, membership behaves as follows.

| Handle passed to `contains` | Outcome |
| --- | --- |
| `User.name` | `true` |
| `User.email` | `false` |
| `Post.id` | Error, even though both entities have an `id` column |
| A newly constructed selectable handle named `"name"` | Error, even if its entity and value types match |

Use the same registry at both boundaries.

- **Building the query.** The typed overloads reject wrong-entity
  columns at compile time. At each `select` call, including a traversal
  target, validate every handle against the target descriptor. Throw
  [`EntQueryConfigurationException`](../../../runtime/src/main/kotlin/entkt/runtime/result/EntQueryConfigurationException.kt)
  synchronously for an unregistered handle, before any terminal or I/O.
  Validation still runs for reads that bypass privacy.
- **Evaluating LOAD.** Validate membership against the current entity mapping
  before testing whether a field was requested, including on full reads.
  A foreign or unregistered handle throws `IllegalArgumentException`
  inside the rule. If it escapes a root or eager LOAD check, the whole read
  fails through `ReadResult.Failed` or `ReadCollectionResult.Failed`.
  For a mutation returning an entity, preserve the
  [write state at the time of failure](#passing-requested-fields-to-load).

### Limits of the guarantee

`requestedFields` records the selected columns. A caller who can choose
`where(User.email eq guess)` and request only `User.id` can still infer a
match. Ordering and edge predicates can reveal information too. Applications
exposing user-controlled filters or ordering must restrict those inputs
separately. See [Privacy Limitations](../../08-privacy-limitations.md).

### Redacting sensitive row values

EntKt owns `Row1` through `Row10`. Kotlin's default data class `toString()`
would print every selected value when a caller logs a row or a list of
rows. Each row must override `toString()` and follow the same
[display contract](../../02-schema.md#common-modifiers) as entities,
write candidates and update patches.

For example, if `User.email` is marked `.sensitive()`, an allowed
`select(User.name, User.email)` result renders as
`Row2(first=Ada, second=<redacted by EntKt>)`. Reading `row.second` or
destructuring the row still returns the actual email.

1. At selection time, build an immutable mask from the **ordered columns**.
   Set bit `i` when [`ColumnMetadata.isSensitive`](../../../runtime/src/main/kotlin/entkt/runtime/driver/ColumnMetadata.kt)
   is true for the column at zero-based position `i`. Selecting email
   twice must redact both slots even though it has one field identity.
2. Pass the mask to every row, including traversal results and
   reads that bypass privacy. LOAD decides access. The mask controls display.
3. The shared `RowRenderer` checks each bit **before** formatting that
   value. For a sensitive slot, emit `ColumnMetadata.REDACTED_VALUE` even
   for null. Never call a sensitive value's `toString()` or inspect the
   elements of a sensitive array. Framework diagnostics must respect the
   same mask.
4. Render public nulls as `null`. For a public top-level primitive array
   or `Array<*>`, use `contentToString()` as in
   [`SensitiveFieldRedaction.kt`](../../../codegen/src/main/kotlin/entkt/codegen/entity/SensitiveFieldRedaction.kt).
   For example, `intArrayOf(1, 2)` prints as `[1, 2]`. Format other
   values normally. This display rule leaves
   [array equality and hashing](#row-equality-and-hashing) unchanged.

Logging an extracted value or serializing row properties can still expose
the value. Applications control how they display and serialize those values.

## Relationships

V1 supports [edge traversal](../../04-queries.md#edge-traversal) to a
projected target and edge predicates (`has` and `exists`). Eager loading
within projections is deferred. For example, this query returns user
IDs and names. It never attaches a list of posts.

```kotlin
val authors = client.users.select(User.id, User.name).query {
  where(User.posts.has { where(Post.published eq true) })
}.all(viewerContext).getOrThrow()
```

Traversal changes the entity being returned. The target projection must
be known before configuring the target query, just as for a root read.
This proposal uses a named `projection` argument on the traversal.

```kotlin
val posts = client.users.query {
  where(User.active eq true)
}.queryPosts(projection = { select(Post.title, Post.createdAt) }) {
  orderBy(Post.createdAt.desc())
  limit(5)
}.all(viewerContext).getOrThrow()
```

This returns `List<Row2<String, Instant>>` with at most five posts **total**.
Source filters, ordering, bounds and interceptors keep their current
meaning. The source users are never returned or LOAD-checked. The `Post`
LOAD rules see exactly `Post.title` and `Post.createdAt`. The same target
scope restrictions apply to direct and many-to-many traversals. A source
query with eager loads remains invalid for traversal.

`loadPosts()` on a full entity supplies `EdgeState<List<Post>>`. A list
of projected rows would violate that type. V1 excludes projected children,
`requestedEdges` and `filterVisible()` on projections. Applications can
select the foreign key and make a second batched projection when they
need both sides.

## Execution and failure handling

1. At `select`, resolve the ordered columns once. Derive `RequestedFields`
   and the redaction mask from those entries. EntKt never caches viewers,
   results or decisions on a selection.
2. At the terminal, check the client binding and lock requirements, then
   resolve the query with the viewer, interceptors, predicates, ordering
   and bounds. Fetch full entities with the requested lock mode in the
   same root read. No preliminary ID query is needed.
3. Evaluate LOAD with the captured `RequestedFields` for each root batch
   returned by storage. Preserve the order of rows and the existing rule
   order. Rules can inspect the full entities.
4. For each allowed entity, read the values in selection order and
   construct the corresponding typed row. Return the existing
   [read results](../../04-queries.md#basic-usage) without exposing the
   hydrated entity to the caller.

A collection keeps one success or root denial per selected row. A denial
does not refill the window. `getOrThrow()` remains strict and
`deniedAsNull()` retains positions, which can reveal that hidden rows
exist. A singular denial is a failure until the caller explicitly opts into
`visibleOrNull()`. See [application boundary handling](../../06-privacy.md#application-boundary-handling).

A configuration error first detected at a terminal returns that
terminal's `Failed` variant before interceptors or SQL. Interceptor
rejections, driver failures, rule exceptions and row construction
exceptions fail the whole read. Preserve typed database conflicts.
Propagate `CancellationException` and JVM `Error` unchanged.

## Implementation boundaries

### Column types and nullability

Define `SelectableColumn<E : Any, V> : ColumnReference<E>` in `:schema`.
`V` is the Kotlin value returned to the reader. For example,
`NullableIntegralColumn<User, Int>` accepts an `Int` in an equality
predicate and selects an `Int?`. A single class cannot inherit both
`SelectableColumn<User, Int>` and `SelectableColumn<User, Int?>`.

Keep shared predicate bases free of `SelectableColumn`. Define concrete
subtypes once per column family in `:schema`. Each implements
`SelectableColumn` once, with `V = T` for required columns or `V = T?` for
nullable columns. Have
[`EntityGenerator`](../../../codegen/src/main/kotlin/entkt/codegen/entity/EntityGenerator.kt)
expose these concrete types on the companion.

- **Scalars.** Preserve the existing predicate, ordering and grouping
  capabilities. Keep nullable handles under
  [`Column<E, *>`](../../../schema/src/main/kotlin/entkt/query/Column.kt)
  with the `Nullable` marker so `isNull()` and `isNotNull()` still resolve.
  This includes the `Column` / `NullableColumn` pair for `BYTES` and
  `PGVECTOR`. Use a required selectable subtype where the generator
  currently instantiates `Column` directly.
- **JSON.** Keep `JsonColumn` as a separate base. Preserve the full
  generic value type on both concrete handles and keep the null checks
  on [`NullableJsonColumn`](../../../schema/src/main/kotlin/entkt/query/NullableJsonColumn.kt).
  Neither handle gains scalar equality, membership or ordering operations.

### Query execution

Share the row classes, `select` overloads and restricted scope across
schemas. Reuse [`EntityQueryScope`](../../../runtime/src/main/kotlin/entkt/runtime/query/EntityQueryScope.kt)
for configuration. Keep `ProjectionQuery` separate from `EntityQueryBuilder`
because the latter's terminals return entities.

Generalize [`ForUpdateQuery`](../../../runtime/src/main/kotlin/entkt/runtime/query/ForUpdateQuery.kt)
to `ForUpdateQuery<Viewer : Any, R : Any>`. Its second parameter represents
the returned value. Existing entity reads keep `R = Entity`. A projected
read keeps the underlying entity type inside the execution plan and
returns the selected row type. Carry that same plan through `skipLocked()`.

Use [`ReadQueryExecutor`](../../../runtime/src/main/kotlin/entkt/runtime/query/execution/ReadQueryExecutor.kt)
for both paths. Forward `QueryLockMode.None`, `ForUpdate` or
`ForUpdateSkipLocked` to root storage. Supply the selection to LOAD
before constructing rows. Calling a full-entity terminal and mapping its
output would already have checked privacy for every field.

V1 makes no promise to reduce SQL columns, decoded bytes or round trips.
A rule can save work by skipping its own secondary reads. No driver or
migration changes are required.

### Passing requested fields to LOAD

Supply an explicit `RequestedFields` to each LOAD evaluation. Build the
rule context in [`PrivacyEvaluator`](../../../runtime/src/main/kotlin/entkt/runtime/privacy/PrivacyEvaluator.kt)
for that invocation. Never store a caller's selection on a shared evaluator
or fall back to an empty selection.

| LOAD path | Source of `requestedFields` |
| --- | --- |
| Projected root or projected traversal target | The selection resolved against the returned entity's mapping. |
| Full query, full traversal target or `findById` | The returned entity's `allRequestedFields`. |
| Eager target of a full entity query | The target's own `allRequestedFields` at each depth. |
| Create `saveAndLoad()`, `createMany()` or update `saveAndLoad()` | The returned entity's `allRequestedFields`, regardless of which fields were written. |

For root and eager batches, pass the fields from
[`EntityGraphLoader`](../../../runtime/src/main/kotlin/entkt/runtime/query/execution/EntityGraphLoader.kt)
through [`LoadPrivacyDispatcher`](../../../runtime/src/main/kotlin/entkt/runtime/query/execution/LoadPrivacyDispatcher.kt)
and the generated client to [`EntityRepository.evaluateLoadPrivacy`](../../../runtime/src/main/kotlin/entkt/runtime/repository/EntityRepository.kt).

[`MutationOperationFactories`](../../../runtime/src/main/kotlin/entkt/runtime/mutation/execution/MutationOperationFactories.kt)
builds separate LOAD evaluators for create and update. Single and bulk
creates share the same LOAD evaluator. These paths bypass the dispatcher,
so each must pass `entity.allRequestedFields` directly from `EntityMapping`
without a downcast.

An invalid handle in a returned entity's LOAD rule throws
`IllegalArgumentException`. If uncaught, the mutation returns
`MutationResult.Failed` with an `EntUnexpectedMutationException` that
retains the original cause. Preserve the
[`MutationWriteState`](../../../runtime/src/main/kotlin/entkt/runtime/result/MutationWriteState.kt)
determined by the mutation executor. A write may already be `Committed`
or `TransactionPending` when this check fails.

## Alternatives and follow-ups

| Approach | Decision |
| --- | --- |
| `vararg` of columns | Loses the static type of each position and the number of positions. |
| `Pair`, `Triple` or chained `zip` | Chaining nests pairs. Numbered rows keep destructuring flat for all supported widths. |
| DTO projections | Deferred. Name-based binding can fail at runtime after a rename. Positional constructors can silently swap same-typed values after a parameter reorder. Applications can map authorized rows in Kotlin. |
| A separate `field { ... }` DSL or `whenRequested` wrapper | Defer. Existing rules can inspect the request and return `Continue` when a check does not apply. |
| Partial entities or automatic null masking | Would confuse omitted fields, denied fields and stored nulls. |
| Generating every column combination | Shared runtime overloads keep generated code independent of the number of combinations. |

[Query-time visibility](../privacy-validation/query-time-visibility-predicates.md)
can later narrow the candidate set before pagination. V1 can ship independently
because ordinary reads still enforce LOAD. SQL column pruning needs an
explicit contract for policy inputs. Even a narrow selection may require
fields used only for authorization. Future [cursor pagination](cursor-pagination.md)
must keep internal cursor keys out of `requestedFields` unless selected.
Counts and aggregates need their own authorization contract.

### Decision to review

- **Traversal syntax.** Confirm the named `projection` argument above.
  A shared selector receiver can reuse the column overloads with one
  generic overload per traversable edge.

## Acceptance tests

| Area | Behavior to verify |
| --- | --- |
| Kotlin API | Compile selections of widths 1–10, including nullable values, IDs, FKs, enums and typed JSON. Reject stale or wrong-entity columns, edges, class tokens, constructor references and unsupported widths. |
| Positional destructuring | Run `val [name, age] = row` and `for ([name, age] in users)` with Kotlin 2.5.0 defaults and with `-Xname-based-destructuring=complete`. Verify selection order and inferred types in both modes. Reject extra bindings in both modes, including a third binding on `Row2`. |
| Column types | Verify nullable and required scalars, bytes, vectors and generic JSON. Only nullable handles support null checks. JSON still rejects scalar predicates and ordering. |
| Scope | Chain `where`, `orderBy`, `limit`, `offset` and `configure` without mutating the original. Accept edge predicates. Reject eager loading, projected index helpers, traversal after projection and selection after `query`. |
| Locking API | Both locking branches preserve the row type, column order, requested fields and redaction mask for both terminals. Reject `skipLocked` before `forUpdate`, locking inside a block and refinement after locking. |
| Lock requirements | Verify missing or expired transactions, unsupported locking and unsupported skipping fail before interceptors or SQL. Preserve database conflicts and cancellation. |
| Concurrent readers | Use two PostgreSQL transactions. Check waiting, disjoint skip-locked windows, empty and null results when all matches are locked, and release on commit and rollback. Skipped rows never reach LOAD. Denied rows stay locked without refilling the window. |
| Column ownership | Reject a same-name, unregistered handle at `select` even under bypass. In LOAD, test a valid omitted column, a fresh same-name handle and `Post.id` on a `User` read. Only the omitted column returns `false`. Check both terminal failure types. |
| Requested fields | Scalar, context-only and batch rules see the same selected columns, including null and ignored components. A repeated column occupies each selected position and has one field identity. A full read includes all mapped fields. |
| Full and eager LOAD | Check `context.requestedFields` on `findById` and eager targets. Verify all mapped fields, including IDs and foreign keys. At each depth a foreign or unregistered handle fails the entire read. |
| LOAD after writes | Check all mapped fields in a LOAD rule for create and update `saveAndLoad()` and each entity in `createMany()`. Include an unchanged field on update. On each path a foreign handle must yield `MutationResult.Failed` with the original cause. Verify `Committed` after commit and `TransactionPending` inside a caller transaction. |
| Write rules | Read `context.requestedFields` in CREATE, UPDATE and DELETE rules. Verify the getter throws `IllegalStateException` naming the entity and operation. If uncaught, verify `MutationResult.Failed` with that cause and `NotPersisted`. No write runs. |
| Authorization | Exercise owner and stranger reads, two simultaneous restrictions, empty policies and explicit bypass. A skipped batch check issues no secondary reads. |
| Isolation | Nested reads and repeated execution under different viewers keep independent field selections and decisions. |
| Row equality | For widths 1–10, read the same values twice into distinct rows, including null components. Verify `assertEquals`, equal hash codes and a single `HashSet` entry. Repeat with equal values from different entities and columns. |
| Row differences | Verify inequality for different arities, swapped distinct values and a change in any one position, including null to non-null. |
| Equality and redaction | Equal values with different masks compare equal, hash equally and deduplicate in a `HashSet` while each row renders according to its own mask. Rows that differ only in a redacted value remain distinct even when they print identically. |
| Row display | For widths 1–10, check row and list output with mixed, reordered, repeated and null sensitive slots. Include a sensitive object whose `toString()` throws. Check privacy bypass, public values and unmodified destructuring. |
| Array display | Check public primitive and object JSON arrays, including null elements and a null slot. Match `contentToString()` for non-null arrays. Mask sensitive arrays and sensitive nulls without invoking an element's throwing `toString()`. |
| Array equality | For `IntArray` and `Array<String>`, sharing the same array yields equal rows with equal hashes. Distinct arrays with identical contents print alike and remain separate in a `HashSet`. Verify equal lists, `Bytes` and `PgVector` deduplicate by value. |
| Results | Distinguish no row, a `Row1` holding null, root denial and whole-query failure. Verify strict unwrapping, explicit null slots and no window refill. Never construct a row for a denied entity. |
| Projected traversal | Exercise direct and many-to-many traversals. Preserve source bounds, interceptor coverage and target ordering. Only target rows lock, even without a projected ID. Verify LOAD runs on the full target with exactly its selected columns in `requestedFields`. Reject source handles. |
| Regression | Existing full reads, eager targets, write-returned entities, transaction clients and rule clients keep their privacy semantics. |
