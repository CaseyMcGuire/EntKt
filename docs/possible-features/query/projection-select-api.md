# RFC: Projection / Select API

**Status** — Proposed. V1 refers to the first release of projections.

A profile directory needs a user's name and age. An account settings page
also needs their email. Both should be able to read the same entity, and
the same LOAD policy should be able to distinguish those requests.

Choose the result type with `select(...)` **before** configuring the query.
Pass the fields that will be returned to the existing LOAD rules. A rule
can skip an expensive email check when the caller only wants a name and
age. EntKt still hydrates the full entity for those rules in v1. Existing
queries and policies require no changes to retain their current behavior.

## Two ways to request the same fields

### Inline selection

```kotlin
val users = client.users.select(User.name, User.age).query {
  where(User.active eq true)
  orderBy(User.name.asc())
  limit(20)
}.all(viewerContext).getOrThrow()

for ((name, age) in users) {
  // name is String and age is Int?
}
```

The result is `List<Row2<String, Int?>>`. Destructure a single row when
reading one user. Destructuring the list itself would select rows by index.

```kotlin
val row = client.users.select(User.name, User.age).query {
  where(User.id eq userId)
}.firstOrNull(viewerContext).getOrThrow() ?: return

val (name, age) = row
val (nameAgain, ageAgain, email) = row  // Compile error. Row2 has no component3().
```

### Application-defined data class

```kotlin
data class UserSummary(
  val name: String,
  val age: Int?,
)

val summaries: List<UserSummary> = client.users.select(UserSummary::class).query {
  where(User.active eq true)
  orderBy(User.name.asc())
  limit(20)
}.all(viewerContext).getOrThrow()
```

Both reads request exactly `User.name` and `User.age`. The predicate on
`User.active` does not add it to the fields returned to the caller.
A privacy rule sees the same field set for either form.

## Query contract

`select(...)` returns an immutable, reusable selection bound to the read
repository. `query()` and `query { ... }` configure a fresh query from that
selection. Only the terminal takes a `ViewerContext` and executes the read.
The same API is available on the read-only client supplied to rules.

| Call | Result type for a projection `R` |
| --- | --- |
| `.all(viewerContext)` | `ReadCollectionResult<R>` |
| `.all(viewerContext).getOrThrow()` | `List<R>` |
| `.firstOrNull(viewerContext)` | `ReadResult<R?>` |
| `.firstOrNull(viewerContext).getOrThrow()` | `R?` |

The projected query block receives `ProjectionQueryScope<Entity>`. It
offers `where`, `orderBy`, `limit` and `offset`, including predicates on
edges. The existing generated entity scope continues to offer eager loads.

```kotlin
client.users.query { loadPosts() }                    // Full entities
client.users.select(User.name).query { loadPosts() }  // Compile error
client.users.query { loadPosts() }.select(User.name)  // Compile error
client.users.select(User.posts)                       // Compile error
```

Kotlin chooses the receiver before checking the block. Allowing
`query { ... }.select(...)` would let callers request an eager load before
EntKt knew it had nowhere to return the loaded entities. There is no
`select` on an already configured query. The projected builder also cannot
switch back to an entity scope through `configure` or a chained operation.

### Inline typing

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

  override fun toString(): String = RowRenderer.render(redactionMask, first, second)
}

interface ProjectionSelector<Viewer : Any, Entity : Any> {
  fun <A, B> select(
    first: SelectableColumn<Entity, A>,
    second: SelectableColumn<Entity, B>,
  ): ProjectionSelection<Viewer, Entity, Row2<A, B>>

  fun <R : Any> select(type: KClass<R>): ProjectionSelection<Viewer, Entity, R>
}
```

| Selection | Type of one row |
| --- | --- |
| `select(User.name)` | `Row1<String>` |
| `select(User.age, User.name)` | `Row2<Int?, String>` |
| `select(Post.id, Post.title, Post.authorId)` | `Row3<Long, String, UUID>` |
| `client.users.select(User.name, Post.title)` | Compile error |
| Zero or more than ten inline arguments | Compile error |

The type of each position includes nullability. For a single nullable
column, a `Row1` whose `first` is `null` represents a matching row. A
successful `firstOrNull` returning `null` means there was no matching row.

In positional destructuring, Kotlin permits fewer variables and arbitrary
variable names. It rejects a binding that requires a missing `componentN()`.
Use a data class when similar types make positions easy to confuse or when
more than ten fields are needed. Repeated inline columns retain their
positions and contribute one entry to the requested field set.

### Data class binding

At `select(Dto::class)`, resolve the primary constructor against generated
metadata for the selected entity. Cache successful bindings by entity
mapping and DTO class. The cache holds only the binding, never a viewer,
an entity, a query result or a privacy decision.

- Match each constructor parameter by its Kotlin property name and exact
  Kotlin type, including nullability and generic arguments. For example,
  `authorId` binds to `Post.authorId` even when the SQL column is `author_id`.
- Bind every parameter, including ones with defaults. Properties declared
  outside the primary constructor do not request additional fields.
- Support IDs, declared fields and generated foreign keys. A typed JSON
  field is one value even when its Kotlin type is a data class or a list.
  EntKt never follows a relationship to satisfy a constructor argument.
- Require a data class with an accessible primary constructor and fully
  resolved types. Reject unknown fields, mismatched types, unbound types and
  nested edge requests with `EntQueryConfigurationException` before I/O.
  Identify the DTO, parameter and expected type without printing row values.

A Kotlin field rename can leave a DTO compiling but break its binding.
An inline reference to the old generated column fails at compile time.
Use the **same resolved binding** to derive the requested fields and to
construct the result. The caller cannot supply a separate field list or a
mapper that receives the unrestricted entity.

## Privacy behavior

Add a read-only `requestedFields` property to
[`PrivacyRuleContext`](../../../runtime/src/main/kotlin/entkt/runtime/privacy/PrivacyRuleContext.kt).
Existing context-only, scalar and batch LOAD rules keep their signatures,
ordering and decision semantics. A rule that ignores the property behaves
as it does today.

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
| `select(UserSummary::class)` | `name`, `age` | Allow | Allow |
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
replace selected values or return part of a denied row. The dedicated
[field-level privacy proposal](https://github.com/CaseyMcGuire/EntKt/pull/3)
remains a possible extension if applications need independently enforced
field policies.

### What counts as requested

- An explicit column or a bound DTO parameter counts even when its value
  is null. An ID or foreign key counts only when included in the output.
- Filtering, sorting, joining, internal decoding and reading a property
  inside a rule never add to the output field set.
- A full entity read requests every mapped field, including a full entity
  returned by an eager load, `findById`, `saveAndLoad` or `createMany`.
  Existing writes that return no entity acquire no extra LOAD check.
- The field set belongs to one LOAD evaluation. All rules for that batch
  share it. A nested read through `context.client` derives its own set,
  even when it reuses the same `ViewerContext`. CREATE, UPDATE and DELETE
  checks retain their existing mutation inputs.
- `ViewerContext.privacyBypass_DANGEROUS(reason)` continues to skip privacy.
  Interceptors, DTO validation and the selected output shape still apply.

The current context is parameterized by viewer and client. It has no entity
type parameter. Preserve that API and validate column ownership at runtime
on a membership check. Reject a foreign or unregistered handle
as a programming error, even if it has the same column name. Silently
returning `false` could skip a mandatory check. Inline `select` itself
checks the entity type at compile time.

### Limits of the guarantee

`requestedFields` records direct disclosure. A caller who can choose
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

1. At binding time, build an immutable mask from the **ordered columns**.
   Set bit `i` when [`ColumnMetadata.isSensitive`](../../../runtime/src/main/kotlin/entkt/runtime/driver/ColumnMetadata.kt)
   is true for the column at zero-based position `i`. Selecting email
   twice must redact both slots even though `requestedFields` lists it once.
2. Pass the mask to every inline row, including traversal results and
   reads that bypass privacy. LOAD decides access. The mask controls display.
3. The shared `RowRenderer` checks each bit **before** formatting that
   value. For a sensitive slot, emit `ColumnMetadata.REDACTED_VALUE` even
   for null. Never call the sensitive value's `toString()`. Render public
   slots normally. Framework diagnostics must respect the same mask.

Applications control their DTOs' `toString()` and serialization. A Kotlin
data class that includes email will print it by default. Logging an
extracted value or serializing row properties also exposes the value.

## Relationships

Keep [traversal](../../04-queries.md#edge-traversal) and edge predicates.
Defer eager loading within projections. For example, this query returns
user IDs and names. It never attaches a list of posts.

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
nested relationship DTOs, `requestedEdges` and `filterVisible()` on
projections. Applications can select the foreign key and make a second
batched projection when they need both sides.

## Execution and failure handling

1. Bind the ordered selection and derive its immutable field set. Reusing
   the selection reuses metadata only.
2. At the terminal, resolve the existing entity query with the supplied
   viewer, interceptors, predicates, ordering and bounds. Fetch and decode
   full entities so arbitrary LOAD rules can inspect every field.
3. Evaluate LOAD once per existing evaluation batch with the requested
   field set. Preserve the order of rows and the existing rule order.
4. Construct a row or DTO only for an allowed entity. Return the existing
   [read results](../../04-queries.md#basic-usage). Never expose the
   hydrated entity through a projection result.

A collection keeps one success or root denial per selected row. A denial
does not refill the window. `getOrThrow()` remains strict and
`deniedAsNull()` retains positions, which can reveal that hidden rows
exist. A singular denial is a failure until the caller explicitly opts into
`visibleOrNull()`. See [application boundary handling](../../06-privacy.md#application-boundary-handling).

An interceptor rejection, driver failure, rule exception or exception
constructing an allowed DTO fails the whole read. Keep cancellation
propagation unchanged. Never convert these failures into denied fields,
missing rows or partial results.

## Implementation boundaries

- **Schema and code generation.** Retain the existing column names and
  predicate operations. A selectable handle carries both the entity and
  the Kotlin type a reader receives. Today `NullableIntegralColumn<User, Int>`
  inherits operations on `Int`, while its selected value must be `Int?`.
  Model that distinction explicitly. A column cannot inherit both
  `SelectableColumn<User, Int>` and `SelectableColumn<User, Int?>`.
  Generate only the field identities, Kotlin types, accessors and
  traversal adapters specific to each schema.
- **Runtime.** Share the row classes, overloads, restricted scope, binding
  and result mapping across entities. Reuse
  [`EntityQueryScope`](../../../runtime/src/main/kotlin/entkt/runtime/query/EntityQueryScope.kt)
  for query configuration and
  [`ReadQueryExecutor`](../../../runtime/src/main/kotlin/entkt/runtime/query/execution/ReadQueryExecutor.kt)
  for reads. Thread the selection through LOAD dispatch to
  [`PrivacyEvaluator`](../../../runtime/src/main/kotlin/entkt/runtime/privacy/PrivacyEvaluator.kt).
  Keep the existing full-entity path as the default for existing callers.
- **Storage.** V1 changes which values the caller receives. It makes no
  promise to reduce SQL columns, decoded bytes or round trips. An application
  can save work by skipping a rule's own secondary reads. No driver or
  migration changes are required.

## Alternatives and follow-ups

| Approach | Decision |
| --- | --- |
| `vararg` of columns | Loses the static type of each position and the number of positions. |
| `Pair`, `Triple` or chained `zip` | Chaining nests pairs. Numbered rows keep destructuring flat for all supported widths. |
| Data classes only | Useful across API boundaries. Inline rows also cover one-off reads with compile-time column checks. |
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

### Decisions to review

- **Traversal syntax.** Confirm the named `projection` argument above.
  A shared selector receiver can reuse the inline and DTO bindings with
  one generic overload per traversable edge.
- **DTO reflection.** Using Kotlin primary constructor metadata would
  require `kotlin-reflect` on the runtime classpath. Decide whether to
  make that dependency optional for applications that only use inline rows.
- **Context outside LOAD.** Prefer a clear error when a write rule accesses
  `requestedFields`. An empty set could make an invalid check silently pass.

## Acceptance tests

| Area | Behavior to verify |
| --- | --- |
| Kotlin API | Compile selections of widths 1–10, including nullable values, IDs, FKs, enums and typed JSON. Reject extra bindings, wrong-entity columns, edges and unsupported widths. |
| Scope | Accept edge predicates. Reject eager loads in the projected scope, including after a chained `where`, and reject `select` after `query`. |
| Binding | Match a renamed SQL column by its Kotlin name. Reject mismatched nullability, unknown fields and nested edges before any driver call. Never invoke a denied row's constructor. |
| Requested fields | Equivalent inline and DTO reads give scalar, context-only and batch rules the same set. Duplicate selections preserve order. A full read includes all mapped fields. |
| Authorization | Exercise owner and stranger reads, two simultaneous restrictions, empty policies and explicit bypass. A skipped batch check issues no secondary reads. |
| Isolation | Nested reads and repeated execution under different viewers keep independent field sets and decisions. A wrong-entity handle in a rule fails loudly. |
| Row display | For widths 1–10, check row and list output with mixed, reordered, repeated and null sensitive slots. Include a sensitive object whose `toString()` throws. Check privacy bypass, public values and unmodified destructuring. |
| Results | Distinguish no row, a `Row1` holding null, root denial and whole-query failure. Verify strict unwrapping, explicit null slots, constructor failures and no window refill. |
| Traversal | Preserve source bounds, interceptor coverage and target ordering. Run target LOAD with only the projected fields and never attach an eager graph. |
| Regression | Existing full reads, eager targets, write-returned entities, transaction clients and rule clients keep their privacy semantics. |
