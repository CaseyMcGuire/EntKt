package entkt.query

/**
 * Marks API that generated code uses and applications should not. `internal` cannot do this:
 * generated code is compiled into the application's module. A generated file opts in at its top;
 * application code that touches a marked declaration does not compile until it opts in too.
 *
 * What is marked, and what each mark protects:
 *
 * - The constructors of the edge predicates and of [EdgeRef]: the code that reads an edge predicate
 *   casts by edge name, which is sound only when generated code built it.
 * - Interceptor registration by raw key: a wrong key would bind an interceptor to the wrong entity.
 * - The functions that carry a query across an edge traversal, and the read-execution host that
 *   the generated client implements.
 * - The interfaces that generated code implements, such as the entity id interfaces, the mutation
 *   drafts and `EntRuleClient`. Naming one is open; implementing one needs the opt-in.
 *
 * It is not a security boundary. Code that opts in takes on these invariants.
 */
@RequiresOptIn(
  message = "Framework-internal entkt API: this surface is wired by generated code " +
    "and is unsupported for application use. Its soundness invariants are " +
    "documented on entkt.query.EntktInternal. If extension code must use it, " +
    "add @OptIn(EntktInternal::class) (or @file:OptIn) and own those invariants.",
  level = RequiresOptIn.Level.ERROR,
)
@Retention(AnnotationRetention.BINARY)
@MustBeDocumented
annotation class EntktInternal
