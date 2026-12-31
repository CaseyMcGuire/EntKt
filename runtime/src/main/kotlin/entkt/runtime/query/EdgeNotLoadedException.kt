package entkt.runtime.query

/**
 * Thrown by [requireLoaded] when the edge was not loaded. A
 * caller reaching this forgot the `load{Edge}` call on the query —
 * a programming error, so this deliberately propagates as an exception
 * and has no result-algebra representation. It sits outside
 * the `EntException` hierarchy, whose `Ent` prefix this project
 * reserves for the structured error family.
 */
class EdgeNotLoadedException : IllegalStateException(
  "Edge was not loaded; select it with the query's load{Edge} method before calling requireLoaded()",
)
