# Queries

The generated `{Entity}Query` builder provides a type-safe API for
filtering, ordering, paginating, traversing edges, and eager loading
related entities.

Returned queries are immutable descriptions. Fluent configuration returns a new
query; statement-style blocks use temporary mutable `{Entity}QueryScope`
receivers. Each terminal executes a fresh read without consuming the query or
changing its configuration. Immutable configuration does not make a bound
transaction client safe for concurrent execution or extend its lifetime.

## Basic Usage

```kotlin
val viewerContext = ViewerContext.AsViewer(AppViewer(userId = currentUserId()))
val users = client.users.query {
    where(User.active eq true)
    orderBy(User.name.asc())
    limit(10)
    offset(20)
}.all(viewerContext).getOrThrow()
```

`.all(viewerContext)` returns `ReadCollectionResult<User>`. Use `.firstOrNull(viewerContext)`
(`ReadResult<User?>`) for single results. Counts, existence checks, and
aggregates are ordinary Kotlin collection operations over those entity reads;
use an explicit privacy-bypass context when the calculation must include rows
the application viewer cannot load.

A `ReadResult` is either `Success(value)` or `Failed(exception)`.
`Success(null)` on a singular lookup is authoritative absence;
privacy denial and operational failure are `Failed` carrying a typed
exception (`EntPrivacyDeniedException`, `EntQueryRejectedException`,
or the original driver exception). Runtime projections cover the
common handling styles without another database call:

- `.getOrThrow()` — return the successful value (absence stays
  `null`) or throw the stored exception directly.
- `.visibleOrNull()` — on a singular result, map *root* LOAD denial
  to `Success(null)`; every other state is unchanged. Privacy as
  absence, made explicit.

Collection reads return `Completed(entries)` or `Failed(exception)`:

- `Completed` contains one `ReadResult<User>` per selected root, in query order.
  A readable root is `Success(user)`; a denied root is `Failed` with its keyed
  root-denial diagnostic, never the denied entity. No matching rows means
  `Completed(emptyList())`. On `Completed`, `entities()` returns these outcomes
  unchanged, without throwing or unwrapping them.
- `Failed` means the query could not produce a reliable collection—for example,
  a database or rule exception, query rejection, or required selected-edge denial.
  It exposes no partially completed entries.

`getOrThrow()` is strict: it returns `List<User>` or throws. Root denials are
aggregated in encounter order using `EntPrivacyDeniedException`.
To retain visible roots and represent denied roots as null entries:

```kotlin
import entkt.runtime.result.deniedAsNull

val users: List<User?> = client.users.query {
    orderBy(User.id.asc())
}.all(viewerContext).deniedAsNull().getOrThrow()
```

For selected roots `[A, denied B, C]`, this returns `[A, null, C]`, not a
filtered list. An empty selection returns `[]`; three denied roots return
`[null, null, null]`. Whole-query failures remain failures. Projections perform
no I/O, additional privacy evaluation, or pagination refilling.

Null slots reveal hidden rows' existence and positions. This is an explicit
application choice, not automatically safe for untrusted clients; denial
diagnostics likewise require an application boundary policy.

Selected edges are loaded only for authorized roots, even when other roots
are denied. Calling strict `getOrThrow()` afterward does not undo that work.
A required-edge denial or operational failure during graph loading fails the
whole collection. Existing `filterVisible()` edge policies are unchanged.

Materializing collection terminals evaluate LOAD privacy over the complete
ordered root result. The first explicit batch privacy rule is invoked once with
that list; each later rule receives the ordered still-unresolved subset after
earlier `Allow` / `Deny` decisions. An ordinary scalar rule adapts by visiting
its supplied subset in order.
`findById(viewerContext, id)` and `firstOrNull(viewerContext)` use the same
evaluator with a singleton when a row exists, and do not invoke LOAD rules on
absence. The exact terminal-supplied `ViewerContext` instance is shared by the
terminal's interceptors, root LOAD phase, and all traversal and eager work.

## Building And Reusing Queries

`where`, `orderBy`, `limit`, and `offset` return new queries when called on a
completed query. Keep their return values:

```kotlin
val base = client.users.query {
    where(User.active eq true)
    orderBy(User.id.asc())
}
val firstPage = base.limit(10)
val secondPage = firstPage.offset(10)
// base still has no limit or offset; firstPage still has no offset.
```

Use `configure { ... }` for block-style refinement, including eager loading:

```kotlin
val withPosts = base.configure {
    limit(10)
    loadPosts { orderBy(Post.createdAt.desc()) }
}
// base has no selected edges.
```

`query { ... }`, `configure { ... }`, traversal blocks, and index-query blocks
accumulate configuration within their scopes. Scopes expose no terminals or
traversal methods. `load{Edge}` methods exist on these scopes, not on completed
queries. Retaining a scope or an edge-load handle cannot change a built query,
including its nested selections or traversal source.

Do not use Kotlin's `apply { ... }` to refine a completed query: it discards the
new values returned by immutable fluent methods. Use `configure` or fluent
chaining instead.

Construction and derivation perform no database I/O. New mutable predicate and
ordering operands are detached when a fluent method returns or a configuration
block finishes. Invalid bounds and oversized predicate inputs throw during
construction; execution-time interceptor and driver failures still produce
`ReadResult.Failed` for singular reads or `ReadCollectionResult.Failed` for collections.

### Full-Client And Rule-Client Query Types

Full-client repositories return `{Entity}Query`. Privacy and validation rules
receive `ReadOnlyEntClient`, whose repositories return `{Entity}ReadQuery`
and expose `{Entity}ReadIndexes` instead of `{Entity}Indexes`.

Both query families use the same `{Entity}QueryScope` configuration DSL and
shared runtime read pipeline. Refinement, index helpers, and traversal preserve
the originating family: traversing from `UserReadQuery` to posts returns
`PostReadQuery`, not `PostQuery`. Transaction scope and privacy bypass do not
change that distinction. The `all` and `firstOrNull` result types are identical
for both families.

Only the full-client family exposes [`forUpdate()`](#locking-reads). It is
absent from rule-client queries, even inside a transaction or under privacy bypass.

## Indexed Query Helpers

When an entity declares indexes, the generated repo exposes an `indexes`
namespace of staged, type-safe builders that make the index-friendly read
paths discoverable from IDE completion. Each helper just seeds the indexed
predicate and hands back the **normal** query builder, so privacy, read
interceptors, eager loading, ordering, and the terminal choices are all
unchanged.

Given:

```kotlin
class Post : EntSchema("posts", clientName = "posts") {
    override val id = EntId.long()
    val authorId by long("author_id")
    val createdAt by instant("created_at")
    val byAuthorCreated = index("idx_posts_author_created", authorId, createdAt)
}
```

a composite index generates one method per **valid left prefix** — each
stage offers only the next indexed column, which keeps you on the index:

```kotlin
// equivalent to query { where(Post.authorId eq userId) }
client.posts.indexes
    .authorId(userId)
    .query()
    .all(viewerContext)
    .getOrThrow()

// equivalent to query { where(Post.authorId eq userId); where(Post.createdAt eq t) }
client.posts.indexes
    .authorId(userId)
    .createdAt(t)
    .query()
```

`query { ... }` accepts the same DSL as `client.posts.query { ... }`;
extra `where(...)` predicates are AND'd with the seeded indexed prefix,
and ordering / pagination / eager loading / terminals all stay available:

```kotlin
client.posts.indexes
    .authorId(userId)
    .query {
        where(Post.published eq true)
        orderBy(Post.createdAt.desc())
        limit(20)
    }
    .all(viewerContext)
    .getOrThrow()
```

### Range blocks

The next ordered indexed column after an equality prefix
(string, numeric, instant, date, or UUID) also gets a range-block overload. A range
block adds at least one bound and at most one lower (`gt`/`gte`) and one
upper (`lt`/`lte`); a range stage ends the chain (it exposes only
`query()`):

```kotlin
client.posts.indexes
    .authorId(userId)
    .createdAt { gte(since); lt(until) }
    .query { orderBy(Post.createdAt.desc()) }
    .all(viewerContext)
    .getOrThrow()
```

An index that includes the schema's `id`, such as
`index("idx_posts_author_id_id", authorId, id)`, gets the same stages for
the id column. That suits paging through one author's posts by id:

```kotlin
client.posts.indexes
    .authorId(userId)
    .id { lt(cursor) }
    .query { orderBy(Post.id.desc()); limit(50) }
    .all(viewerContext)
    .getOrThrow()
```

### The unique terminal

When a bound prefix exactly matches a non-nullable **unique** index, the
stage exposes a single-row terminal alongside `query()`:

```kotlin
val result = client.users.indexes.email("a@example.com").find(viewerContext)
// ReadResult<User?> — Success(user), Success(null) on a miss,
// Failed(EntPrivacyDeniedException) on denial, Failed(e) otherwise

client.users.indexes.email("a@example.com").find(viewerContext).getOrThrow()
// User? — miss is null; denial and failure throw

client.users.indexes.email("a@example.com").find(viewerContext).visibleOrNull().getOrThrow()
// User? — miss OR root LOAD denial → null
```

A composite unique index exposes `find()` only at its full stage —
a partial prefix exposes `query()` but not `find()`.

### What generates a helper

Helpers come from explicit `index(...)` declarations and the unique
indexes synthesized by `field.uniqueIndex()` / `belongsTo(...).uniqueIndex()`.
Method names are the generated column-ref property names (e.g.
`author_id` → `authorId`), never the storage column name. V1 helper
parameters are non-null, so to query a `NULL` indexed value use the
normal `query { where(col.isNull()) }`. The generator skips
raw-SQL partial indexes, native / non-btree indexes (e.g. pgvector
HNSW/IVFFlat), and indexes over btree-incompatible columns (JSON,
pgvector, bytes).

## Predicates

Predicates are built from the typed column references on the entity's
companion object. Each column type exposes operators appropriate for its
type.

### Comparison Operators

Available on all column types:

```kotlin
User.name eq "Alice"        // equal
User.name neq "Bob"         // not equal
User.name `in` listOf("Alice", "Bob")   // IN
User.name notIn listOf("Charlie")       // NOT IN
```

Available on typed enum columns:

```kotlin
Ticket.priority eq Priority.HIGH
Ticket.priority `in` listOf(Priority.LOW, Priority.MEDIUM)
```

Available on ordered columns (`String`, `Int`, `Long`, `Float`, `Double`,
`Instant`, `LocalDate`, `UUID`):

```kotlin
User.age gt 18              // greater than
User.age gte 18             // greater than or equal
User.age lt 65              // less than
User.age lte 65             // less than or equal
```

Date predicates take `java.time.LocalDate` directly, without converting to a
timestamp or choosing a timezone:

```kotlin
client.calendarEvents.query {
    where(CalendarEvent.startsOn gte LocalDate.of(2026, 1, 1))
    where(CalendarEvent.startsOn lt LocalDate.of(2027, 1, 1))
    orderBy(CalendarEvent.startsOn.asc())
}.all(viewerContext).getOrThrow()
```

Available on string columns:

```kotlin
User.email contains "example"       // LIKE '%example%'
User.email hasPrefix "alice"        // LIKE 'alice%'
User.email hasSuffix "@test.com"    // LIKE '%@test.com'
```

Available on nullable columns:

```kotlin
User.age.isNull()           // IS NULL
User.age.isNotNull()        // IS NOT NULL
```

### Compound Predicates

Combine predicates with `and` / `or`:

```kotlin
client.users.query {
    where(
        (User.active eq true) and (User.age gte 18)
    )
}

client.users.query {
    where(
        (User.age gte 65) or (User.email hasSuffix "@admin.example.com")
    )
}
```

Parentheses control precedence naturally since `and` / `or` are infix
functions that return `Predicate` values.

### Chaining `where()`

Multiple `where()` calls accumulate predicates -- they are AND'd together
at query time:

```kotlin
client.users.query {
    where(User.active eq true)
    where(User.age gte 18)
    // Equivalent to: active = true AND age >= 18
}
```

## Ordering

Use the `.asc()` and `.desc()` methods on column references:

```kotlin
client.users.query {
    orderBy(User.age.desc())
    orderBy(User.name.asc())
}
```

Multiple `orderBy()` calls add successive sort keys.

### UUID order

A UUID column sorts and range-compares in the database's order, which is not
the order of `java.util.UUID.compareTo`. PostgreSQL compares UUIDs byte by
byte. `compareTo` compares each half as a signed number, so an id that starts
with `8` through `f` sorts before one that starts with `0` through `7`:

| Position | Database | `UUID.compareTo` |
|----------|----------|------------------|
| First | `7fffffff-ffff-4fff-8fff-ffffffffffff` | `80000000-0000-4000-8000-000000000000` |
| Second | `80000000-0000-4000-8000-000000000000` | `7fffffff-ffff-4fff-8fff-ffffffffffff` |

For random UUIDs the two orders disagree on about half of all pairs.

Keep every comparison in the query. Do not call `sorted()`, `maxOf`, `minOf`
or `compareTo` on UUIDs and expect the database's order, and do not decide in
Kotlin whether a row comes before or after a cursor. A keyset page puts both
the cursor test and the ordering in the query:

```kotlin
client.conversations.query {
    where(
        (Conversation.updatedAt lt cursor.updatedAt) or
            ((Conversation.updatedAt eq cursor.updatedAt) and (Conversation.id lt cursor.id)),
    )
    orderBy(Conversation.updatedAt.desc())
    orderBy(Conversation.id.desc())
    limit(50)
}.all(viewerContext).getOrThrow()
```

### Vector distance ordering (pgvector)

For `pgvector` columns (see
[Schema -> Native Column Types](02-schema.md#native-column-types-postgres-pgvector)),
order by distance to a query vector for nearest-neighbor search. Import
`entkt.postgres.vector.*` for the distance helpers:

```kotlin
import entkt.postgres.vector.*

val q = PgVector.of(embeddingModel.embed("kotlin orm"))

client.articles.query {
    orderBy(Article.embedding.cosineDistance(q).asc())   // nearest first
    limit(20)
}
```

- `cosineDistance(q)`, `l2Distance(q)`, and `innerProduct(q)` use the
  corresponding pgvector distance calculation. The query vector is passed as a
  value, just like other query inputs.
- Use `.asc()` for most-similar-first -- this holds for `innerProduct` too, since
  pgvector's `<#>` is the *negative* inner product. `.desc()` is farthest-first.
- Rows with a null embedding sort last in both directions.
- The query vector's dimensions must match the column or you get a field-named
  error; a non-Postgres driver rejects distance ordering with a capability error.

Vector columns also support exact-match `eq` / `neq` / `in` / `notIn`, though
similarity ordering is the typical access path.

## Pagination

```kotlin
client.users.query {
    limit(10)
    offset(20)
}
```

Both reject negative values at the call. `limit(0)` is legal and means
what it says — no rows — on every terminal that reads rows, including
the single-result ones:

```kotlin
client.users.query { limit(0) }.firstOrNull(viewerContext).getOrThrow()  // → null
client.users.query { limit(0) }.all(viewerContext).getOrThrow()          // → []
```

Note that `limit(n)` above 1 doesn't change what a first-row terminal
returns — it already fetches a single row.

## Aggregations

Generated queries expose only entity terminals. Calculate collection facts in
Kotlin after the read:

```kotlin
val activeUsers = client.users.query {
    where(User.active eq true)
}.all(viewerContext).getOrThrow()

val activeCount = activeUsers.size
val anyActive = activeUsers.isNotEmpty()
```

Use `firstOrNull()` when only existence matters and you do not need the full
collection:

```kotlin
val emailTaken = client.users.query {
    where(User.email eq "alice@example.com")
}.firstOrNull(viewerContext).getOrThrow() != null
```

Both forms materialize entities and therefore run LOAD privacy. For an
intentional storage-wide calculation, supply an explicit bypass context:

```kotlin
val systemVc = ViewerContext.privacyBypass_DANGEROUS("billing report")
val orders = client.orders.query {
    where(Order.status eq Status.SHIPPED)
}.all(systemVc).getOrThrow()

val units = orders.sumOf { it.quantity }
val latest = orders.maxOfOrNull { it.placedAt }
val countByStatus = orders.groupingBy { it.status }.eachCount()
```

A calculation that compares UUIDs in Kotlin, such as `maxOfOrNull { it.id }`,
uses `UUID.compareTo` and not the database's order. See
[UUID order](#uuid-order).

The bypass is visible at the operation boundary and applies to the complete
entity read; read interceptors still run. These calculations honor the query's
ordering, limit, offset, and selected edge loads because they operate on the
materialized result. Generated clients do not expose database-native count,
existence, or aggregate terminals. For a large set where materialization is
inappropriate, use an application-owned storage query with an explicitly
documented authorization boundary.

## Edge Traversal

Query builders expose methods for traversing edges. Given a `User` declaring
`val posts by hasMany<Post>()`, the generated query builder has:

### `queryPosts()` -- follow an edge

Returns a new `PostQuery` scoped to the posts belonging to the matched
users:

```kotlin
val postsOfActiveUsers = client.users
    .query { where(User.active eq true) }
    .queryPosts()
    .all(viewerContext)
    .getOrThrow()  // List<Post>
```

Traversal methods take the same defaulted receiver block as
`client.posts.query { ... }` and the indexed query helpers, so the
target query's shape can live inside the call:

```kotlin
val recentPosts = client.users
    .query { where(User.active eq true) }
    .queryPosts {
        where(Post.published eq true)
        orderBy(Post.id.desc())
        limit(10)
    }
    .all(viewerContext)
    .getOrThrow()
```

The block configures the *target* query only — it is exactly
equivalent to chaining `.where(...)`, `.orderBy(...)`, `.limit(...)`
on the query `queryPosts()` returns. The source selection is captured
before the block runs, so nothing in the block can change which source
rows are traversed.

Traversal follows the source query **as written**: source `where`,
`orderBy`, `limit`, and `offset` select which source rows are
traversed. For example:

```kotlin
client.users.query {
    orderBy(User.createdAt.desc())
    limit(10)
}.queryPosts().all(viewerContext).getOrThrow()
```

means "posts whose author is one of the 10 most-recently-created
users." Three details worth pinning:

- **Source ordering selects the source rows; it does not order the
  target rows.** Posts above come back in target order — order the
  target query (`queryPosts { orderBy(Post.createdAt.desc()) }`) if
  post order matters.
- **A target `limit` is a total target-row limit**, not "N posts per
  user." Use `loadPosts { limit(n) }` for per-source eager-load
  shaping.
- **Target rows are never duplicated** by fan-out, even when several
  selected source rows reach the same target (many-to-many).

Traversal does not apply source LOAD privacy: source rows only
define the target query and are not returned. Target rows keep the
normal collection semantics — `all()` retains one outcome per target row;
`getOrThrow()` throws when any target in the selected window is denied.
Callers that need source LOAD privacy to
decide which rows are traversed should materialize the source query
first with `all(viewerContext).getOrThrow()` (a denied source row throws rather than being
skipped), then query the target by id.

### `has` / `hasWhere` -- edge predicates

Filter entities based on whether related entities exist:

```kotlin
// Users who have at least one post
client.users.query {
    where(User.posts.has())
}

// Users who have a published post
client.users.query {
    where(User.posts.has { where(Post.published eq true) })
}
```

The same `has { ... }` API works for direct and many-to-many edges.

## Edge Loading

By default, relationships are unloaded. Use the generated `load{Edge}()`
methods to select the relationships materialized for the returned
entities — `{Edge}` is always the delegated Kotlin edge declaration on
the schema, never a storage string or a pluralized type name. Loading
preserves the query's result root: `loadPosts()` returns the same users
and fills `user.edges.posts`, while `queryPosts()` *changes* the result
root to posts. No relationship accessor ever performs implicit database
I/O — an edge is either selected up front or stays `Unloaded`.

```kotlin
val users = client.users.query {
    where(User.active eq true)
    loadPosts {
        where(Post.published eq true)
        orderBy(Post.createdAt.desc())
    }
}.all(viewerContext).getOrThrow()

// Access loaded edges
users.forEach { user ->
    val posts: EdgeState<List<Post>> = user.edges.posts
    // EdgeState.Unloaded            = loadPosts() was not called
    // EdgeState.Loaded(emptyList()) = loaded, but no matching posts
    // EdgeState.Loaded([...])       = loaded with data
    val loaded: List<Post> = posts.requireLoaded()
}
```

Because `{Edge}` is the delegated declaration, two edges to the same
target type keep their distinct roles, and a storage name never leaks
into the API:

```kotlin
class User : EntSchema("people", clientName = "users") {
    val authoredPosts by hasMany<Post>()
    val reviewedPosts by hasMany<Post>()
}

client.users.query {
    loadAuthoredPosts()   // not loadPosts, loadPostEdges, or loadUser
    loadReviewedPosts { orderBy(Post.createdAt.desc()) }
}.all(viewerContext).getOrThrow()
```

`val directories by hasMany<Directory>()` generates `loadDirectories()`
and identifies the relationship as `directories`. No separate string is
needed, and nothing is derived from the `Directory` type or an English
pluralizer.

The executor is set-based: each configured eager edge collects the
IDs of every current parent, batch-loads the related entities with
one `IN (id1, id2, ...)` query, and runs each nested eager edge once
for the ordered distinct union of retained targets — never once per
parent group. Framework-issued relationship-read counts are bounded
by configured eager paths, not by how many parents have data. That
is an execution detail, not part of the method's contract:
`load{Edge}()` promises relationship materialization, not a fixed
SQL strategy or statement count — many-to-many edges add a junction
read.

Every eager target query executes one deterministic *effective
order*: the caller's `orderBy` terms followed by the target primary
key ascending, unless the caller already ordered by the primary key.
That order drives storage reads, per-parent windows, privacy-batch
order, and association order — so tied rows enter a finite window
deterministically. Interceptors see the effective order on
`shape.orderBy` and the caller-authored terms separately on
`shape.callerOrderBy` / `hasCallerOrderBy`; root (non-eager) queries
gain no framework ordering term.

`limit` and `offset` inside a `load...()` block apply **per parent**, not
to that batched query — `loadPosts { limit(5) }` gives each user their
first five posts, not five posts across all users. How the window
executes depends on the edge kind and the driver. On a driver with
native per-parent windows (PostgreSQL), a direct to-many edge pushes
the window into storage — one statement ranks each parent's targets
with the effective order and returns only in-window rows, with the
parent keys transported as a single typed array. Every other edge kind —
and every driver without the capability — emulates the window in memory: the
driver fetches every matching row and the runtime slices each
parent's window in Kotlin, so a finite window bounds the result, not
the rows fetched. Both strategies
select exactly the same rows; they follow the same effective order
with its primary-key tie-breaker. The same per-parent semantics hold
for to-one edges, where at most one target exists per parent: a
positive limit is already satisfied, while `limit(0)` loads no target
and any positive offset steps past the only candidate.

### One Selection Per Edge

A query selects each edge at most once. A second `load{Edge}` call for
the same edge throws `EntQueryConfigurationException` immediately — the
first block is never silently replaced or merged:

```kotlin
client.users.query {
    loadPosts { where(Post.published eq true) }
    loadPosts { orderBy(Post.createdAt.desc()) } // throws
}
```

Compose all configuration for one edge in one block. Executing the
same fully configured query object more than once is not a duplicate
selection — the selected graph remains part of the query until the
query object is discarded.

The rejection also covers re-entrant selection (`load{Edge}` called
again from inside its own configuration block) — a failed selection is
removed from the temporary scope, so a caught error allows that selection to
be retried.

The complete selected graph is frozen during construction. Changing a retained
scope or calling `filterVisible()` on an escaped handle cannot change either an
in-flight read or any later execution of that query. To add another edge,
derive a new query with `configure { ... }`; the original remains unchanged.
An edge already selected on the original cannot be selected again in the new
scope.

### Traversal Cannot Carry Selected Source Edges

`query{Edge}` traversal rejects a source query with selected edges: a
traversal changes the result root, so there is no coherent graph to carry
across. Traverse first, then select loads on the target query:

```kotlin
client.users.query { loadPosts() }.queryPosts()   // throws

client.users.query { where(User.active eq true) }
    .queryPosts { loadComments() }                // fine
    .all(viewerContext)
    .getOrThrow()
```

### Eager Privacy and `filterVisible()`

Eager loading is strict by default: if LOAD privacy denies any eagerly
loaded target, the whole read fails with
`Failed(EntPrivacyDeniedException(SelectedEdgePath(steps), ...))` — no partial
graph, no silently omitted target. The exception's `origin` carries the
schema-edge path from the root to the denied target, so root denial
(`Root`) and eager denial stay distinguishable; `visibleOrNull()` maps
only *root* denial to absence, so adding an eager load can never make a
visible root look absent.

For each eager query, LOAD privacy receives one ordered batch of the distinct
targets that remain in at least one parent's requested window, in effective
target order. A shared many-to-many target is evaluated once, not once per
parent. Strict mode reports the first denied target after evaluating that
batch; `filterVisible()` removes every denied target from every group that
references it. Nested eager paths repeat the contract once per logical edge
step: a nested edge's privacy batch holds the ordered distinct union of every
parent group's retained targets, not one batch per group.

Each `load{Edge} { ... }` call returns an `EdgeLoad` handle. Calling
`filterVisible()` on it opts that one edge into retaining only visible
targets:

```kotlin
val users = client.users.query {
    where(User.active eq true)
    loadPosts {
        orderBy(Post.createdAt.desc())
        limit(10)
    }.filterVisible()
}.all(viewerContext).getOrThrow()
```

With `filterVisible()`, a denied to-one target loads as
`EdgeState.Loaded(null)` and denied to-many targets are omitted from
the loaded list — without scanning beyond the selected eager-load
window to replace them. The setting applies only to that exact edge
(nested eager loads must opt in independently), never changes root
denial behavior, and does not suppress eager-query rejection or
ordinary driver/materialization failures. Ignoring the returned handle
keeps the strict default.

### Nested Edge Loading

Nested `load{Edge}` calls select a multi-level graph. Every nested
block is the ordinary generated query DSL for that relationship's
target, so its fields, query operations, traversals, and loadable
edges all complete normally:

```kotlin
val users = client.users.query {
    loadPosts {
        where(Post.published eq true)

        loadComments {
            orderBy(Comment.createdAt.asc())
        }
    }
}.all(viewerContext).getOrThrow()
```

### The `Edges` Data Class

Each entity with edges gets a nested `Edges` data class:

```kotlin
data class User(
    val id: UUID,
    val name: String,
    // ...
    val edges: Edges = Edges(),
) {
    data class Edges(
        val posts: EdgeState<List<Post>> = EdgeState.Unloaded,
    )
}
```

The `edges` container itself is never null — it defaults to an empty
`Edges()`. Each edge carries an explicit `EdgeState`, so loaded vs
unloaded is a first-class distinction:

- `user.edges.posts` is `EdgeState.Unloaded` when `loadPosts()` was not
  called
- `EdgeState.Loaded(emptyList())` means the edge was loaded but no
  related entities exist
- To-one edges (e.g. `article.edges.author`) are `EdgeState<Author?>`;
  `Loaded(null)` means the edge was requested but no target was returned
  — distinct from `Unloaded`. This holds even for a required foreign
  key: eager predicates, interceptors, `limit(0)`, or an offset can all
  exclude the target.

Four helpers cover the access patterns:

- `state.isLoaded` — `true` for any `Loaded`, including a loaded `null`
  or empty list
- `state.requireLoaded()` — the loaded value; throws
  `EdgeNotLoadedException` (an `IllegalStateException` — a
  programming error, not a read failure) when the edge was not
  requested. Use it when the
  surrounding query always requests the edge.
- `state.loadedOrNull()` — the `Loaded` wrapper or `null`; preserves the
  `Unloaded` vs `Loaded(null)` distinction
- `state.valueOrNull()` — the value or `null`; deliberately collapses
  `Unloaded` and `Loaded(null)` when the caller doesn't need to tell
  them apart

## Read-Path Interceptors

An interceptor is a hook that runs on every read query for an entity (or
across every entity for a global interceptor), with a chance to *narrow*
the query (add predicates, clamp limits) or reject it before execution.
The mechanism is generic; common uses are tenant scoping, max-limit
guards, and request annotation for tracing.

Interceptors are registered at client construction:

```kotlin
val client = EntClient(driver) {
    interceptors {
        // Per-entity: narrow every Post read to the viewer's tenant.
        // `tenantId` is a property of the application's own viewer type.
        posts(
            interceptor = QueryInterceptor { scope, ctx ->
                when (val viewerContext = ctx.viewerContext) {
                    is ViewerContext.AsViewer -> scope.addPredicate(
                        Post.tenantId eq viewerContext.viewer.tenantId,
                    )
                    // Trusted operations read every tenant.
                    is ViewerContext.PrivacyBypass -> Unit
                }
            },
            name = "tenant-scope",
        )
        // Global: cap unbounded scans at 1000 rows on every entity.
        global(
            interceptor = GlobalQueryInterceptor { scope, _ ->
                scope.rejectIfLimitGreaterThan(1000) {
                    "unbounded reads not allowed; pass query { limit(N) }"
                }
            },
            name = "max-limit",
        )
    }
}
```

Names are mandatory and unique within their scope (per-entity scopes
are independent; globals share one namespace). Names starting with
`framework:` are reserved for framework-owned interceptors installed
by schema mixins.

### What interceptors see

Each interceptor's `intercept(scope, context)` runs once per terminal
read. The `context` carries:

- `context.operation: ReadOperation` — which read fired
  (`BY_ID`, `FIRST`, `ALL`, `EDGE_TRAVERSAL`, `EDGE_PREDICATE`,
  `EAGER_LOAD`, `EAGER_JUNCTION`, `DELETE_CANDIDATES`)
- `context.viewerContext` — the operation's `ViewerContext`, either `AsViewer`
  or `PrivacyBypass`; interceptors run for both
- `context.rootEntity` / `context.currentEntity` /
  `context.sourceEntity` / `context.edgeName` / `context.path` —
  set for traversal / eager / edge-predicate steps; null/empty
  for root reads
- `context.isEagerSubquery` — true iff the operation is
  `EAGER_LOAD` or `EAGER_JUNCTION`
- `context.lockMode` — read-only `QueryLockMode.None`, `ForUpdate`, or
  `ForUpdateSkipLocked` for this step's `currentEntity`. Locking terminals still use `ALL` / `FIRST`;
  traversal-source, eager, and edge-predicate steps report `None`.

The `scope` exposes only operations that *narrow* the query:

- `addPredicate(predicate)` — AND with existing predicates
  (per-entity scope only; globals can't add typed predicates)
- `requireLimitAtMost(max)` — clamp the effective limit
- `setDefaultLimitIfAbsent(default)` — set a default when caller
  set none
- `rejectIfLimitGreaterThan(max) { reason }` — reject with
  `code = "max_limit_exceeded"` if unbounded or above `max`
- `addAnnotation(key, value)` — attach diagnostic metadata visible to
  the current and later interceptors through `scope.shape.annotations`
- `reject(reason, code)` — short-circuit the chain

Interceptors cannot remove caller predicates, raise caller-set
limits, change ordering, swap the table, or change lock intent. That property —
"reduce or reject, never broaden" — is part of the interceptor API.

### Rejection mapping

`scope.reject(...)` is converted at the API boundary:

| Terminal shape | On rejection |
|---|---|
| Singular reads (`findById`, `firstOrNull`, `find`) | `ReadResult.Failed(EntQueryRejectedException)` — `.getOrThrow()` throws it; `.visibleOrNull()` leaves it unchanged |
| Collection reads (`all`) | `ReadCollectionResult.Failed(EntQueryRejectedException)` — `.getOrThrow()` throws it; `.deniedAsNull()` leaves it unchanged |

Rejections are never collapsed to `null` or an empty list.

`EntQueryRejectedException` exposes direct properties — `entityType`,
`reason`, optional `code`, and the rejecting interceptor's
`interceptor` name — so callers can branch on those fields without
parsing the message.

`EntQueryConfigurationException` is a different failure family:
deterministic application misuse discovered by the query DSL itself —
selecting one edge twice, or a selected edge-load graph reaching a
`query{Edge}` traversal. Configuration operations throw it immediately.
It carries `entityType` and `reason`.

### Ordering and traversal

Within a single terminal, per-entity interceptors run before
globals, each in registration order. Each interceptor sees a live
shape reflecting prior mutations (`scope.shape` re-derives on
every access).

For traversal chains like
`client.users.query().queryGroups().queryPosts().all(viewerContext)`,
each step fires the appropriate entity's interceptors with its
own `QueryContext`:

- `queryGroups()` — fires `User.interceptors` with
  `operation = EDGE_TRAVERSAL`
- `queryPosts()` — fires `Group.interceptors` with
  `operation = EDGE_TRAVERSAL`
- `.all(viewerContext)` — fires `Post.interceptors` with
  `operation = ALL`, `sourceEntity = Group`, `edgeName = "posts"`,
  `path = [User→groups→Group, Group→posts→Post]`

Eager loads (`load{Edge} { ... }`) fire the related entity's
interceptors with `operation = EAGER_LOAD`. `has { ... }` edge
predicates fire the related entity's interceptors with
`operation = EDGE_PREDICATE`. This means an interceptor that hides
deleted articles also prevents those articles from satisfying
`User.articles.has()`. The same behavior applies to many-to-many
edges.

An eager many-to-many step additionally fires the JUNCTION entity's
interceptors with `operation = EAGER_JUNCTION` before its junction
discovery read, so interceptor predicates registered on the junction
(tenant scoping, `ExcludeDeleted`) decide which junction rows
contribute relationships, exactly as they narrow direct junction
reads. Junction LOAD *privacy* deliberately does NOT run on
discovery — junction rows are never materialized to the caller
here, and the fail-closed model would otherwise fail every
many-to-many read for schemas without junction Allow rules — so a
junction guarded only by privacy rules (no interceptors) still
contributes every relationship to eager loading. The M2M `queryX()`
traversal and `has {}` lowerings do not yet run junction-entity
interceptors either (see the junction read-interceptors RFC for the
open phases).

## Locking Reads

Call `forUpdate()` on a completed full-client query to lock its root rows
without updating them or running mutation privacy, validation, or hooks:

```kotlin
val user = client.withTransaction { tx ->
    val locked = requireNotNull(tx.users.query {
        where(User.id eq userId)
    }.forUpdate().firstOrNull(viewerContext).orRollback())

    // Read related state and make changes using tx while the user row stays locked.
    locked
}.getOrThrow()
```

`forUpdate()` returns `ForUpdateQuery<Viewer, Entity>`, which exposes
`all(viewerContext): ReadCollectionResult<Entity>` and
`firstOrNull(viewerContext): ReadResult<Entity?>`, plus the immutable
`skipLocked()` option described below. Finish filtering, ordering,
pagination, traversal, and eager selection before calling it. Construction
performs no I/O; each terminal runs a fresh read on the original client binding.
Later query branches cannot change that captured description.

The terminal requires an active transaction and a supporting driver. Otherwise
it returns the terminal's `Failed` variant with `TransactionRequiredException` or
`UnsupportedDriverCapabilityException`, before interceptors or SQL. A root-client
query is not automatically rebound to an active transaction; use the `tx`
repositories. An escaped transaction-bound locking query cannot execute after
the transaction ends.

Read interceptors and LOAD privacy run normally. PostgreSQL acquires locks
before LOAD evaluation, and keeps them until commit or rollback—even if LOAD
denies roots or `visibleOrNull()` / `deniedAsNull()` projects those denials to null. Read failures
do not automatically mark the transaction rollback-only; use `orRollback()` when
failure should stop the transaction. A database statement failure can still
abort it. Singular absence remains a successful null, not a locked target.

Recognized PostgreSQL deadlocks and serialization failures return
the terminal's `Failed(EntDatabaseConflictException(...))`, retaining the SQLSTATE
as `code` and the original driver exception as `cause`. This also applies to
ordinary root and eager reads. Neither null projection hides these failures.
Use `orRollback()` to stop immediately and preserve the conflict at the transaction
boundary; ignoring an aborted read can instead lead to a later transaction-aborted
error. See [Conflicts and transaction outcomes](#conflicts-and-transaction-outcomes).

Only the final root rows are locked. For example,
`tx.users.query().queryPosts().forUpdate()` locks posts, not the source users.
Eager-loaded entities and junction rows remain ordinary reads. Locking a parent
does not automatically lock descendants or prevent inserts; cooperating writers
must follow the same locking protocol.

`limit` and `offset` retain native database behavior, with no hidden ID
preselection or page refilling. PostgreSQL also locks rows skipped by `OFFSET`,
and concurrent predicate rechecks can leave locks on rows not returned.
An explicit cursor predicate can avoid stepping past rows with an offset.

### Skipping locked rows

Call `skipLocked()` after `forUpdate()` to omit rows whose row locks cannot be
acquired immediately instead of waiting for those rows:

```kotlin
client.withTransaction { tx ->
    val available = tx.users.query {
        orderBy(User.id.asc())
        limit(10)
    }.forUpdate().skipLocked().all(viewerContext).orRollback()

    // Work with these rows through tx while their locks remain held.
}.getOrThrow()
```

`skipLocked()` returns a new `ForUpdateQuery`; it performs no I/O and does not
change the original wrapper's waiting behavior. It is available only on that
wrapper, not on ordinary queries, rule-client queries, or query configuration
scopes. A supporting driver and an active transaction are still required.
Unsupported drivers return the terminal's `Failed(UnsupportedDriverCapabilityException)`
before interceptors or SQL, never silently falling back to waiting.

PostgreSQL executes `FOR UPDATE OF <root alias> SKIP LOCKED`. Skipped root rows
are omitted from root LOAD evaluation. Returned roots follow the ordinary privacy and eager
loading pipeline; privacy denials still fail the read and do not cause another
row to be fetched. Acquired locks remain held until commit or rollback, even
after a privacy denial. Source, eager, and junction reads remain unlocked.

`all()` can succeed with an empty list and `firstOrNull()` with null even when
matching rows exist but are locked by another transaction. `LIMIT` applies to
the available rows; native `OFFSET` behavior still locks available rows stepped
past. EntKt adds no preselection or page-refilling queries.

This is useful for concurrent queue consumers, not for a complete or stable
view of matching rows. For a job queue, persist the claim before committing;
the row lock alone does not reserve work after the transaction ends. Skip-locked
reads can still wait on table-level locks and do not eliminate transaction
conflicts or guarantee fairness. See the
[PostgreSQL locking-clause documentation](https://www.postgresql.org/docs/current/sql-select.html#SQL-FOR-UPDATE-SHARE).

The following are deliberately unavailable at compile time:

```kotlin
tx.users.query { forUpdate() }                // source configuration
tx.posts.query { loadAuthor { forUpdate() } } // eager configuration
tx.users.query().forUpdate().queryPosts()     // traversal after locking
context.client.users.query().forUpdate()      // privacy/validation rule client
```

There is no `FOR SHARE`, `NOWAIT`, automatic transaction creation, or automatic retry.

## Transactions

Queries participate in transactions automatically when using a
transaction-scoped client. `withTransaction` runs its block with a
`TransactionScope` receiver and an `EntTransactionClient` parameter,
then returns the exhaustive `TransactionResult<T>`:

```kotlin
val posts = client.withTransaction { tx ->
    val user = tx.users.create { name = "Alice"; email = "a@b.com" }
        .saveAndLoad(viewerContext)
        .orRollback()
    tx.posts.query {
        where(Post.authorId eq user.id)
    }.all(viewerContext).orRollback()
    // Both operations run in the same transaction
}.getOrThrow()
```

`orRollback()` — available only inside the scope — returns a successful
read or mutation value; on a `Failed` result it stops the block so the
transaction rolls back. A mutation failure produced through the `tx`
client marks the scope rollback-only even if its result is ignored, so
a normally returning block still rolls back and reports the first
recorded failure. If the block throws, the transaction rolls back.
The compiler warns about a read or mutation in the block whose result is
dropped, which is what a missing `orRollback()` looks like, and about a
`withTransaction` whose own result is dropped; see
[Dropped Results](operation-lifecycle.md#dropped-results).
`TransactionResult` is `Success(value)` or
`Failed(exception, transactionState)` with `transactionState` either
`NotCommitted` (the transaction did not commit) or `OutcomeUnknown`;
`.getOrThrow()` rethrows the exact stored exception for `NotCommitted`, including
a confirmed rollback or a recognized definitive commit rejection.
If EntKt cannot establish whether the transaction committed, it instead throws
`EntTransactionOutcomeUnknownException` with the stored exception as
its cause. Callers needing the complete state without throwing can
inspect `TransactionResult.Failed` directly.
`EntTransactionClient` exposes repositories but has no `withTransaction`
member, so nested client transactions do not
compile. At the lower-level driver API, an already-transactional driver
still throws `NestedTransactionUnsupportedException` before the nested
block runs.

`EntClient` and `EntTransactionClient` both implement the generated
`EntClientScope` interface, which contains repositories but no transaction
entry point or configuration APIs. Helpers that should operate with either client can
accept this interface instead of overloading on the two concrete types.
`beforeCreate` and `beforeUpdate` hook contexts expose the same narrow type,
plus the operation's `ctx.viewerContext`, so nested repository operations can
pass the exact context explicitly without making nested client transactions
reachable through `ctx.client`.

For write-side transaction discipline — `TransactionRequirement`
(client-level write guardrail) and `UpdateConsistency.Pessimistic`
(per-save row-locking update mode) — see [Hooks → Execution
Order](05-hooks.md#execution-order) and
[Drivers → Locking (RFC #4)](10-drivers.md#locking-rfc-4).

### Conflicts and transaction outcomes

Conflicts retain the result type of the operation that encountered them:

- A recognized database conflict during a read uses `EntDatabaseConflictException`
  inside `ReadResult.Failed` for singular reads or `ReadCollectionResult.Failed`
  for collection reads.
- A recognized mutation-statement conflict uses `EntConflictException` inside
  `MutationResult.Failed`, preserving its entity, operation, and mutation write state.
- A recognized conflict during transaction commit uses `EntDatabaseConflictException`
  inside `TransactionResult.Failed`, with the final transaction state reported separately.
- When a classified database conflict propagates through a mutation—for example,
  from a hook's locking read, returned-entity loading, or owned transaction commit—
  `MutationResult.Failed` contains `EntMutationDatabaseConflictException`. Its `code`
  exposes the database conflict code, and its `cause` retains the classified database
  exception and original driver cause. Its write state comes from the enclosing mutation,
  not from the nested operation.

All three exception types implement `EntConflictFailure`, so application boundaries
can recognize the shared category without parsing driver exceptions. The existing
`EntConflictException` also covers optimistic-concurrency rejections, which do not
necessarily abort a transaction. The marker itself is not a retry policy.
At a mutation boundary, inspect `writeState` first: a post-write conflict can still
report `Committed` or `TransactionPending`, and an uncertain owned commit remains
`PersistenceUnknown`. A confirmed owned-transaction rollback reports `NotPersisted`.

For PostgreSQL, SQLSTATE `40001` identifies a serialization failure and `40P01`
identifies a deadlock. If a commit call receives a recognized conflict with a
server error response, EntKt reports `NotCommitted`. If the commit outcome is
uncertain—for example, the connection drops before its acknowledgement—EntKt
reports `OutcomeUnknown`. A subsequent successful rollback does not prove that
the earlier commit failed. Cleanup failures remain diagnostic information and
cannot erase a confirmed commit rejection.

Check the transaction state before interpreting its exception:

```kotlin
// result is returned by client.withTransaction { tx -> ... }
if (result is TransactionResult.Failed) {
    if (result.transactionState == TransactionFailureState.OutcomeUnknown) {
        // Reconcile the outcome; the transaction may have committed.
    } else if (result.exception is EntConflictFailure) {
        // Report a concurrency conflict, or apply an explicit retry policy.
    } else {
        throw result.exception
    }
}
```

No automatic retries, rereads, or changes to hook/privacy behavior are added.
If you choose to retry a known-aborted transaction, rerun the **entire transaction**,
including its reads and decisions, and ensure external side effects are safe to
repeat. `NotCommitted` covers only the managed database transaction, not another
connection or an external service. See PostgreSQL's
[serialization failure guidance](https://www.postgresql.org/docs/current/mvcc-serialization-failure-handling.html).
