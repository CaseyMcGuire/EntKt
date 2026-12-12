package entkt.runtime.rule

import entkt.query.EntktInternal

@OptIn(EntktInternal::class)
internal class TestRuleClient(val name: String = "test") : EntRuleClient
