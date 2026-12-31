# Lifecycle Hooks

Hooks let you run code before or after entity operations. They receive
the actual generated types (not raw maps), so you get full type safety.

## Registering Hooks

Hooks are registered once at `EntClient` construction time. The examples below
assume the relevant [privacy policies](06-privacy.md#policies) are
also registered; hooks do not authorize operations.

```kotlin
val client = EntClient(driver) {
    hooks {
        users {
            beforeSave { it.setUpdatedAt(Instant.now()) }
            beforeCreate { it.setCreatedAt(Instant.now()) }
            afterCreate { user -> println("Created: ${user.name}") }
        }
        posts {
            beforeSave { it.setUpdatedAt(Instant.now()) }
        }
    }
}
```

## Hook Types

| Hook | Receives | When | Use Case |
|------|----------|------|----------|
| `beforeSave` | `UserBeforeSaveState` | Before both create and update, before validation | Timestamps, computed fields |
| `beforeCreate` | `UserBeforeCreateState` | Create only, after `beforeSave` | Set creation-only defaults, query related data |
| `afterCreate` | `User` | After successful insert | Logging, notifications |
| `beforeUpdate` | `UserBeforeUpdateState` | Update only, after `beforeSave` | Audit trails, normalize patch |
| `afterUpdate` | `User` | After successful update | Cache invalidation |
| `beforeDelete` | `User` | Before deletion | Cleanup, cascading side effects |
| `afterDelete` | `User` | After successful delete | Logging, cascading cleanup |

## Scalar and Batch Hooks

There are two callback contracts. `ActionHook<T>` performs work and returns
`Unit`; it is used by `afterCreate`, `afterUpdate`, `beforeDelete`, and
`afterDelete`. `TransformingHook<T>` returns the state passed to the next
hook; it is used by `beforeSave`, `beforeCreate`, and `beforeUpdate`. Both
may perform side effects or throw—these names describe return behavior,
not purity.

The ordinary trailing-lambda form is a scalar hook. Both kinds automatically
adapt when a lifecycle phase contains several values:

```kotlin
interface BatchActionHook<in T> {
    fun runBatch(elements: List<T>)
}

fun interface ActionHook<in T> : BatchActionHook<T> {
    fun run(element: T)

    override fun runBatch(elements: List<T>) {
        elements.forEach { run(it) }
    }
}

interface BatchTransformingHook<State> {
    fun transformBatch(states: MutationBatch<State>): MutationBatch<State>
}

fun interface TransformingHook<State> : BatchTransformingHook<State> {
    fun transform(state: State): State

    override fun transformBatch(states: MutationBatch<State>): MutationBatch<State> =
        states.mapStates(::transform)
}
```

Use `batchActionHook` or `batchTransformingHook` when one callback should
see the whole ordered phase batch—for example, to share one timestamp
across all creates:

```kotlin
import entkt.runtime.hook.batchActionHook
import entkt.runtime.hook.batchTransformingHook

users {
    beforeCreate(
        batchTransformingHook<UserBeforeCreateState> { states ->
            val now = clock.now()
            states.mapStates { it.setCreatedAt(now) }
        },
    )
    afterCreate(
        batchActionHook<User> { entities ->
            println("Created ${entities.size} users")
        },
    )
}
```

The explicit batch factories avoid making a lambda ambiguous between one
element and a batch. Batch and scalar hooks register under the same Kotlin
lifecycle names and share one registration order; there are no
`beforeCreateBatch`-style Kotlin methods. A batch hook receives a singleton
batch for a scalar operation and is not invoked for an empty phase.

Action hooks receive a read-only `List`: they return no per-item result.
Transforming hooks receive a `MutationBatch`; `mapStates` and
`mapStatesIndexed` preserve its identity, size, and order. Returning a batch
from a different invocation is rejected.

## Shared Before-Save State

`beforeSave` receives an immutable `{Entity}BeforeSaveState` containing
`FieldPatch` properties for fields and foreign-key IDs that can change on both
create and update. Immutable schema fields are available only in
`{Entity}BeforeCreateState`. A shared hook works for both operations:

```kotlin
users {
    beforeSave { state ->
        state.setUpdatedAt(Instant.now())
    }
}
```

Setters return a replacement state. Return that state from the hook to apply
the change; return the input state when a hook only performs a side effect.
Read pending values directly from the state's `FieldPatch` properties.

## Hook Client Access

`beforeCreate` and `beforeUpdate` states expose `client: ReadWriteEntClient`.
This is the generated repository surface that `EntClient` implements and
that a transaction block receives, so helpers accepting it work in either
context:

```kotlin
fun emailIsTaken(
    client: ReadWriteEntClient,
    viewerContext: ViewerContext<AppViewer>,
    email: String,
): Boolean = client.users.indexes.email(email).find(viewerContext).getOrThrow() != null
```

The interface exposes every generated repository. The hook state separately
exposes `viewerContext`, so a nested read uses
`emailIsTaken(state.client, state.viewerContext, email)`. The interface deliberately
does not expose `withTransaction()` or client configuration.
Consequently, a hook cannot start a transaction that would be independent
outside a transaction and nested inside one. Repository operations issued
through `state.client` still use the same driver and transaction as the save.

## Before-Update State

The `beforeUpdate` hook receives an immutable `{Entity}BeforeUpdateState` with:

- **`client`** — the transaction-safe `ReadWriteEntClient` described above.
- **`viewerContext`** — the exact context supplied to the update terminal; pass
  it to nested reads or mutations issued through `client`. Hooks also run for a
  privacy bypass, so branch on the context's case before reading a viewer.
- **`before`** — the current stored entity, loaded before any update hooks run.
  This load is not blocked by LOAD privacy. The default
  `UpdateConsistency.ReadCurrent` provides a current snapshot.
  `UpdateConsistency.Pessimistic` must be used inside `withTransaction` and
  prevents concurrent updates to the row until the transaction completes.
  See [Drivers — Transactions](10-drivers.md#transactions) for capability
  requirements.
- **Field properties** — the requested patch as accumulated *up to this hook*,
  exposed directly as `FieldPatch<T>` (`Unset` or `Set(value)`). Calling
  `setName(...)` or `unsetName()` returns a new state without changing the
  input. The next hook receives the returned replacement. Required fields use
  `FieldPatch<T>` and nullable fields use `FieldPatch<T?>`; only nullable
  fields can carry `Set(null)`.
- **`pendingEdges`** — a read-only `${Entity}PendingEdgeOps`
  value with one `PendingEdgeOps<TargetIdType>` field per
  `throughLink` M2M edge. Every hook for the save sees the
  same snapshot, and hooks cannot change it. Each per-edge value carries
  `requestedSet?`, `requestedAdds`, `requestedRemoves` — the
  caller's intent fields. `requestedAdds` and `requestedRemoves`
  are disjoint by construction (the mutator rejects same-id
  mixed-direction at the call site, so `add(x); remove(x)` throws
  before either set could receive `x`). Schemas without
  link-table M2M edges still get an empty
  `${Entity}PendingEdgeOps` so the state shape is uniform.
  Privacy and validation rules see the post-junction-read
  computed delta (added / removed) via `item.edgeChanges` on their rule input — see
  [Privacy](06-privacy.md) and [Validation](07-validation.md).

The state exposes no `save()` terminal or relationship mutators such as
`tags.add(...)`, `tags.remove(...)`, or `tags.set(...)`.

```kotlin
import entkt.runtime.mutation.orElse  // folds FieldPatch.Unset → fallback, Set → value

users {
    beforeUpdate { state ->
        val current = state.before.name
        val pending = state.name.orElse(current)
        if (pending != current) {
            println("Name changing from $current to $pending")
        }
        state
    }
}
```

Untouched hook-state properties return `FieldPatch.Unset`. Nullable properties
distinguish it from `FieldPatch.Set(null)`, which explicitly clears the field.

`unset{Field}()` is available on immutable before-hook states. It returns
a new state with the assignment removed, distinct from `setFoo(null)`
(an explicit clear for nullable fields). These methods are not callable
from the public create or update draft:

```kotlin
client.users.update(id) {
    name = "x"
    unsetName()        // ✗ won't compile — unset is hook-only
}
```

Return the replacement state from `beforeSave`, `beforeCreate`, or
`beforeUpdate` to apply an unset.

### Field nullability in hooks

Generated `BeforeSaveState`, `BeforeCreateState`, and `BeforeUpdateState`
setters follow schema nullability. A required `name` field exposes
`setName(value: String)` and a `FieldPatch<String>` property; `setName(null)`
is a compile error. Nullable fields expose nullable setter arguments and
can carry `FieldPatch.Set(null)` to explicitly clear the value.

`unsetName()` removes the assignment and returns a new state. On create,
this allows a schema default to apply, or triggers required-input validation
when no default exists. On update, it preserves the stored value unless an
update default applies. Hooks can still fill missing create inputs:

```kotlin
import entkt.runtime.mutation.FieldPatch

users {
    beforeCreate { state ->
        if (state.name === FieldPatch.Unset) {
            state.setName("Anonymous")
        } else {
            state
        }
    }
}
```

## Execution Order

For a **create** operation, the full execution order is:

1. Enforce the configured transaction requirement.
2. Run `beforeSave`, then `beforeCreate`.
3. Check required inputs, apply defaults, and check storage shape.
4. Run CREATE privacy and entity validation.
5. Persist the entity.
6. Run `afterCreate`.
7. For `saveAndLoad()`, apply LOAD privacy to the returned entity.
   `save()` discloses no entity and skips this step.

For an **update**:

1. Enforce transaction and consistency requirements.
2. Load the current entity. An absent target is
   `MutationResult.Failed(EntTargetAbsentException)` (write state
   `NotPersisted`) from both `save()` and `saveAndLoad()`.
3. Capture pending edge intent, then run `beforeSave` and `beforeUpdate`.
   Each hook receives the state returned by the preceding hook in its phase;
   `beforeUpdate` starts with the assignments returned by `beforeSave`. Every
   `beforeUpdate` hook sees the same read-only `pendingEdges` snapshot.
4. Apply update defaults and check storage shape.
5. Calculate `edgeChanges`, then run UPDATE privacy and entity validation.
6. Persist scalar and edge changes.
7. Run `afterUpdate`.
8. For `saveAndLoad()`, apply LOAD privacy to the returned entity.

An assignment-free update — an empty request, or one whose hooks removed
every change — is not an error. It still establishes that the target
exists and runs every pre-write phase (hooks, storage-shape checks,
UPDATE privacy, entity validation), but skips persistence and
`afterUpdate`, then completes as `Success`: `save()` returns `Unit`,
`saveAndLoad()` returns the current entity under the ordinary LOAD
contract.

For a **delete** (`deleteById(viewerContext, id)`):

1. Enforce the configured transaction requirement.
2. Reload the current row by id. An absent row returns `Success(false)`,
   and none of the later steps run.
3. Run DELETE privacy and entity validation against the reloaded row.
4. Run `beforeDelete`.
5. Delete the entity.
6. Run `afterDelete` — only when the final delete actually removed the
   row (a row that disappears after reload skips it).

Hooks transform pending state or perform trusted side effects (timestamps,
logging, notifications). Use
[privacy](06-privacy.md) for authorization and
[validation](07-validation.md) for data model invariants.

## Hooks and Transactions

Hooks are automatically inherited by transaction-scoped clients:

```kotlin
val viewerContext = ViewerContext.AsViewer(AppViewer(userId = currentUserId()))
val client = EntClient(driver) {
    policies { users(UserPolicy) } // Your application's policy.
    hooks {
        users {
            beforeSave { it.setUpdatedAt(Instant.now()) }
        }
    }
}

client.withTransaction { tx ->
    // The beforeSave hook fires here too -- no re-registration needed
    tx.users.create { name = "Alice"; email = "a@b.com" }.save(viewerContext).orRollback()
}.getOrThrow()
```

## Multiple Hooks

You can register multiple hooks of the same type. They run in
registration order. For a multi-item phase the order is hook-major: each hook
handles every item before the next registered hook starts. A scalar hook's
adapter visits the items in encounter order.

```kotlin
users {
    beforeSave { it.setUpdatedAt(Instant.now()) }
    beforeSave { state ->
        println("Pending name: ${state.name}")
        state
    }
    // Both run, in order.
}
```

For hooks `A` and `B` and items 1 and 2, the observable order is
`A(1), A(2), B(1), B(2)`, not the complete hook chain for item 1 followed by
item 2. Before-hook states returned by `A` are passed to `B` and to later
lifecycle phases. Hooks are not executed concurrently.

## Bulk Operations and Hooks

Bulk operations (`createMany`, `deleteMany`) fire lifecycle hooks in
phase-major batches and run their database work in one transaction (the
caller's, or an EntKt-owned one when the caller has none).

```kotlin
client.users.createMany(
    viewerContext,
    { name = "Alice"; email = "alice@example.com" },
    { name = "Bob"; email = "bob@example.com" },
).getOrThrow()
// beforeSave(all), beforeCreate(all), insertMany, afterCreate(all)

client.users.deleteMany(viewerContext, User.active eq false).getOrThrow()
// select candidates, beforeDelete(all), ID-scoped delete, afterDelete(actual removals)
```

For `createMany`, every before hook finishes before CREATE privacy,
validation, or the single logical batch insert; every returned row is hydrated
before `afterCreate` begins. For `deleteMany`, DELETE privacy and validation
finish before `beforeDelete`; `afterDelete` receives only the preflight
entities whose IDs the driver reports as actually removed.

An ordinary hook failure rolls back an EntKt-owned batch. In a caller-owned
transaction it marks the scope rollback-only even if the returned failure is
ignored. Database rollback cannot undo messages, network calls, or other
external side effects performed by hook code. `createMany` also has a distinct
returned-LOAD disclosure phase after `afterCreate`; see
[Operation Lifecycle](operation-lifecycle.md#bulk-operations) for its commit
and `writeState` caveat.
