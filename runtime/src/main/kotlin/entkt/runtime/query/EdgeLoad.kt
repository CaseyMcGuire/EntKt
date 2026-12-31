package entkt.runtime.query

/**
 * Returned by a generated `load<Edge> { ... }` call, to configure that one edge load.
 *
 * By default a target that a LOAD rule denies fails the whole read. [filterVisible] keeps only the
 * visible targets for this edge: a denied to-one target loads as null, and denied to-many targets
 * are left out, with no further rows fetched to replace them. Nested edge loads do not inherit it,
 * and it does not turn any other failure into success.
 */
interface EdgeLoad<out ParentScope> {
  fun filterVisible(): ParentScope
}
