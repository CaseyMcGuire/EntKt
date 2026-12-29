package entkt.runtime.rule

import entkt.query.EntktInternal

/**
 * Marker for clients supplied to privacy and validation rules.
 *
 * The generated `ReadOnlyEntClient` interface extends this and adds one read repository per entity.
 * The marker identifies the role; the generated interface provides the read-only API.
 */
@SubclassOptInRequired(EntktInternal::class)
interface EntRuleClient
