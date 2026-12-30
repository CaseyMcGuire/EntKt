package entkt.postgres.vector

/** The distance a `pgvector` index is built for, with the operator class that provides it. */
enum class VectorMetric(val opclass: String) {
  Cosine("vector_cosine_ops"),
  L2("vector_l2_ops"),
  InnerProduct("vector_ip_ops"),
}
