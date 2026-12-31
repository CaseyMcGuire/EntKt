package entkt.runtime.query

/**
 * DSL-side mutable holder generated `EntClientConfig` exposes
 * through an `interceptors { ... }` block. Application code calls
 * `posts(...)` / `users(...)` (one per entity) and `global(...)`
 * to register. Client construction copies the completed holder
 * before any generated repository becomes visible.
 *
 * Name validation runs at registration time:
 *  - `name` is mandatory (the DSL methods require it as a
 *    parameter, so this is enforced at compile time).
 *  - Application names must not start with `framework:`
 *    (validated here at construction; throws
 *    IllegalArgumentException).
 *  - Names must be unique within their scope (per-entity scopes
 *    are independent; globals share one namespace) — validated
 *    when the entry is added.
 */
public class EntInterceptorsConfig<Viewer : Any> public constructor() {
  private val perEntity: MutableMap<String, MutableList<RegisteredInterceptor<Viewer, *>>> = linkedMapOf()
  private val globalsList: MutableList<RegisteredGlobalInterceptor<Viewer>> = mutableListOf()

  /**
   * Add a per-entity interceptor scoped to [scopeKey] (the
   * generated DSL passes the entity's repo property name like
   * `"posts"`). Generated DSL calls this from per-entity helper
   * methods.
   *
   * `@EntktInternal` because the pairing between [scopeKey] (a
   * raw string) and the interceptor's `E` type parameter is the
   * typed-scope soundness boundary: register
   * `QueryInterceptor<Viewer, User>` under `"posts"` and the cast in
   * [entityInterceptorsFor] silently produces a wrong-entity
   * interceptor at lookup time. The generated typed DSL
   * (`interceptors { posts(...) }`) pairs them correctly and
   * opts in once at file scope. Application code calling this
   * directly must accept the soundness invariant.
   */
  @entkt.query.EntktInternal
  public fun <E : Any> addEntity(
    scopeKey: String,
    name: String,
    interceptor: QueryInterceptor<Viewer, E>,
  ) {
    validateApplicationName(name, scopeKey)
    val list = perEntity.getOrPut(scopeKey) { mutableListOf() }
    require(list.none { it.name == name }) {
      "Duplicate interceptor name '$name' for entity scope '$scopeKey'"
    }
    list.add(RegisteredInterceptor(name, interceptor))
  }

  /**
   * Add a global interceptor.
   *
   * `@EntktInternal` for symmetry with [addEntity]. Application
   * code goes through the typed DSL
   * (`interceptors { global(...) }`); direct calls take the
   * raw-registration opt-in.
   */
  @entkt.query.EntktInternal
  public fun addGlobal(name: String, interceptor: GlobalQueryInterceptor<Viewer>) {
    validateApplicationName(name, "global")
    require(globalsList.none { it.name == name }) {
      "Duplicate global interceptor name '$name'"
    }
    globalsList.add(RegisteredGlobalInterceptor(name, interceptor))
  }

  /**
   * Supplies the read query resolver with the configured entity
   * interceptors. The unchecked cast here is the other half
   * of the soundness boundary established at [addEntity];
   * `@EntktInternal` keeps it off the application-callable
   * surface.
   */
  @entkt.query.EntktInternal
  @Suppress("UNCHECKED_CAST")
  public fun <E : Any> entityInterceptorsFor(scopeKey: String): List<RegisteredInterceptor<Viewer, E>> =
    (perEntity[scopeKey] ?: emptyList()) as List<RegisteredInterceptor<Viewer, E>>

  /** The configured global interceptor chain, in registration order. */
  @entkt.query.EntktInternal
  public fun globals(): List<RegisteredGlobalInterceptor<Viewer>> = globalsList

  /**
   * Copy every registration into a new configuration. Later registrations on
   * this one do not reach the copy. The interceptors themselves are shared.
   */
  @entkt.query.EntktInternal
  public fun deepCopy(): EntInterceptorsConfig<Viewer> {
    val copy = EntInterceptorsConfig<Viewer>()
    for ((scopeKey, registrations) in perEntity) {
      copy.perEntity[scopeKey] = registrations.toMutableList()
    }
    copy.globalsList.addAll(globalsList)
    return copy
  }

  private fun validateApplicationName(name: String, scope: String) {
    require(name.isNotBlank()) { "Interceptor name must not be blank (scope='$scope')" }
    require(!name.startsWith(FRAMEWORK_INTERCEPTOR_PREFIX)) {
      "Interceptor name '$name' uses the reserved 'framework:' prefix " +
        "(scope='$scope') — that prefix is reserved for framework-owned " +
        "interceptors installed via schema mixins. Pick a different name."
    }
  }
}
