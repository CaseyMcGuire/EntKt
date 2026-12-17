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

/** The kind of a [GeneratedMember], used for the wording of the error. Members of different kinds still collide. */
internal enum class GeneratedMemberKind {
    PROPERTY,

    /** A `var`, kept apart from [PROPERTY] because two of them can also clash on their JVM setter. */
    MUTABLE_PROPERTY,
    FUNCTION,
    NESTED_TYPE,
    CONSTRUCTOR_PARAMETER,
}

/** Two or more members of one generated class that share a name. */
internal data class MemberCollision(
    /** The entity name of the schema the class is generated for. */
    val schema: String,
    /** The generated class the members are on. */
    val artifact: String,
    /** The name the members share. For a setter clash it is the setter, written `setActive(…)`. */
    val name: String,
    /** The colliding members, in the order the manifest lists them. */
    val sources: List<GeneratedMember>,
)

/** The members of every class that codegen generates for one schema. */
internal class GeneratedMemberManifest(
    val schema: String,
    val members: List<GeneratedMember>,
) {
    /** One collision for each class and name that more than one member has, sorted by class and name. */
    fun findCollisions(): List<MemberCollision> {
        val byName = members.groupBy { it.artifact to it.name }
            .filter { (_, members) -> members.size > 1 }
            .map { (key, members) ->
                MemberCollision(
                    schema = schema,
                    artifact = key.first,
                    name = key.second,
                    sources = members,
                )
            }

        // Two settable properties with different names can share a JVM setter:
        // `isActive` and `active` both set through `setActive`.
        val bySetter = members
            .filter { it.kind == GeneratedMemberKind.MUTABLE_PROPERTY }
            .groupBy { it.artifact to jvmSetterName(it.name) }
            .filter { (_, members) -> members.map { it.name }.distinct().size > 1 }
            .map { (key, members) ->
                MemberCollision(
                    schema = schema,
                    artifact = key.first,
                    name = "${key.second}(…)",
                    sources = members,
                )
            }

        return (byName + bySetter)
            .sortedWith(compareBy({ it.artifact }, { it.name }))
    }
}

/**
 * The JVM setter name Kotlin gives a property. `isActive` sets through `setActive`,
 * as `active` does, whatever the property's type.
 */
internal fun jvmSetterName(propertyName: String): String {
    val usesIsPrefix = propertyName.length > 2 &&
        propertyName.startsWith("is") &&
        !propertyName[2].isLowerCase()
    return if (usesIsPrefix) {
        "set" + propertyName.substring(2)
    } else {
        "set" + propertyName.replaceFirstChar { it.uppercaseChar() }
    }
}
