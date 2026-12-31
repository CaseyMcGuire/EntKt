package entkt.runtime.query

/**
 * The interceptors that the generated client's `interceptors { ... }` block registers: one list per
 * entity, and one list of global ones. A name must not start with `framework:` and must be unique
 * within its list.
 */
public class EntInterceptorsConfig<Viewer : Any> public constructor() {
  private val perEntity: MutableMap<String, MutableList<RegisteredInterceptor<Viewer, *>>> = linkedMapOf()
  private val globalsList: MutableList<RegisteredGlobalInterceptor<Viewer>> = mutableListOf()

  /**
   * Registers an interceptor for the entity whose repository property is named [scopeKey]. Nothing
   * checks that the interceptor's entity type belongs to that key, so only the generated DSL, which
   * pairs them correctly, should call this.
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

  /** Registers a global interceptor. Application code uses the generated `interceptors { global(...) }`. */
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
