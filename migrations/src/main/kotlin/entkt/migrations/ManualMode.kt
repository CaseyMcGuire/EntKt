package entkt.migrations

/** What migration generation does when a change needs a hand-written step, such as a dropped column. */
enum class ManualMode {
  /** Fail. */
  FAIL,

  /** Write the migration with a list of the manual steps and a guard that stops it from running until they are done. */
  ACKNOWLEDGE_AND_ADVANCE,
}
