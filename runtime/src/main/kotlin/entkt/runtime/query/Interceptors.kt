package entkt.runtime.query

/**
 * Reserved-prefix string for framework-owned interceptor names.
 * Application interceptors must NOT register with a name starting
 * with this prefix.
 */
public const val FRAMEWORK_INTERCEPTOR_PREFIX: String = "framework:"
