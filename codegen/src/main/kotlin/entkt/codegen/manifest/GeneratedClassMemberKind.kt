package entkt.codegen.manifest

/** The kind of a [GeneratedClassMember], used for the error's wording. Members of different kinds still collide. */
internal enum class GeneratedClassMemberKind {
    PROPERTY,

    /** A `var`, kept apart from [PROPERTY] because two of them can also clash on their JVM setter. */
    MUTABLE_PROPERTY,
    FUNCTION,
    NESTED_TYPE,
    CONSTRUCTOR_PARAMETER,
}
