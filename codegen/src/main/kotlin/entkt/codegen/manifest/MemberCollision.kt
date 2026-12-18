package entkt.codegen.manifest

/** Two or more members of one generated class that share a name. */
internal data class MemberCollision(
    /** The entity name of the schema the class is generated for. */
    val schema: String,
    /** The generated class the members are on. */
    val className: String,
    /** The name the members share. For a setter clash it is the setter, written `setActive(…)`. */
    val name: String,
    /** The colliding members, in the order the manifest lists them. */
    val sources: List<GeneratedClassMember>,
)
