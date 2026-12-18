package entkt.codegen.manifest

/** The members of every class that codegen generates for one schema. */
internal class GeneratedClassMemberManifest(
    val schema: String,
    val members: List<GeneratedClassMember>,
) {
    /** One collision for each class and name that more than one member has, sorted by class and name. */
    fun findCollisions(): List<MemberCollision> {
        val byName = members.groupBy { it.className to it.name }
            .filter { (_, members) -> members.size > 1 }
            .map { (key, members) ->
                MemberCollision(
                    schema = schema,
                    className = key.first,
                    name = key.second,
                    sources = members,
                )
            }

        // Two settable properties with different names can share a JVM setter:
        // `isActive` and `active` both set through `setActive`.
        val bySetter = members
            .filter { it.kind == GeneratedClassMemberKind.MUTABLE_PROPERTY }
            .groupBy { it.className to jvmSetterName(it.name) }
            .filter { (_, members) -> members.map { it.name }.distinct().size > 1 }
            .map { (key, members) ->
                MemberCollision(
                    schema = schema,
                    className = key.first,
                    name = "${key.second}(…)",
                    sources = members,
                )
            }

        return (byName + bySetter)
            .sortedWith(compareBy({ it.className }, { it.name }))
    }

    /**
     * The JVM setter name Kotlin gives a property. `isActive` sets through `setActive`,
     * as `active` does, whatever the property's type.
     */
    private fun jvmSetterName(propertyName: String): String {
        val usesIsPrefix = propertyName.length > 2 &&
            propertyName.startsWith("is") &&
            !propertyName[2].isLowerCase()
        return if (usesIsPrefix) {
            "set" + propertyName.substring(2)
        } else {
            "set" + propertyName.replaceFirstChar { it.uppercaseChar() }
        }
    }
}
