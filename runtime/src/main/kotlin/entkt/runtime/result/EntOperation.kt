package entkt.runtime.result

/**
 * The operation an exception is about. It has the four operations of
 * [entkt.runtime.privacy.PrivacyOperation], and [QUERY] and [EDGE_MUTATION].
 */
enum class EntOperation {
  LOAD,
  QUERY,
  CREATE,
  UPDATE,
  DELETE,
  EDGE_MUTATION,
}
