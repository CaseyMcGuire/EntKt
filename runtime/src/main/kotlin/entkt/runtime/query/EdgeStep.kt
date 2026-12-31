package entkt.runtime.query

import kotlin.reflect.KClass

data class EdgeStep(
  val source: KClass<*>,
  val edgeName: String,
  val target: KClass<*>,
)
