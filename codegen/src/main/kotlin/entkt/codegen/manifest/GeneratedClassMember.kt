package entkt.codegen.manifest

/** One property or function of a class that codegen generates for a schema. */
internal data class GeneratedClassMember(
    /** The generated class the member is on, such as `Post`, `Post.Companion` or `PostBeforeUpdateState`. */
    val className: String,
    val name: String,
    val kind: GeneratedClassMemberKind,
    /**
     * Where the member comes from, worded to fit the error message, such as `field 'title'`.
     * The source of a member the schema author cannot rename starts with `fixed` or `data-class synthesized`.
     */
    val source: String,
)
