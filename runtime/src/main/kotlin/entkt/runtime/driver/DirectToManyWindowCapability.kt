package entkt.runtime.driver

public enum class DirectToManyWindowCapability {
  /** [DatabaseDriver.queryDirectToMany] applies per-parent windows in storage. */
  NATIVE,

  /**
   * The runtime groups all matching rows from [DatabaseDriver.query] by parent
   * and applies each parent's window in memory.
   */
  EMULATED,
}
