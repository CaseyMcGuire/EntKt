package entkt.runtime.privacy

/**
 * The kind of operation being privacy-checked.
 */
enum class PrivacyOperation {
  LOAD,
  CREATE,
  UPDATE,
  DELETE,
}
