package entkt.codegen.manifest

/** One property or function of a class that codegen generates for a schema. */
internal data class GeneratedMember(
    /** The generated class the member is on, such as `Post`, `Post.Companion` or `PostBeforeUpdateState`. */
    val artifact: String,
    val name: String,
    val kind: GeneratedMemberKind,
    /** Where the member comes from, worded to fit the error message, such as `field 'title'`. */
    val source: String,
)
