package entkt.codegen.manifest

/** The kind of a [GeneratedMember], used for the wording of the error. Members of different kinds still collide. */
internal enum class GeneratedMemberKind {
    PROPERTY,

    /** A `var`, kept apart from [PROPERTY] because two of them can also clash on their JVM setter. */
    MUTABLE_PROPERTY,
    FUNCTION,
    NESTED_TYPE,
    CONSTRUCTOR_PARAMETER,
}
