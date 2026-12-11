plugins {
    alias(libs.plugins.kotlin.jvm)
    `java-gradle-plugin`
    alias(libs.plugins.maven.publish)
    alias(libs.plugins.dokka)
}

repositories {
    mavenCentral()
}

dependencies {
    // The plugin itself only needs the Gradle API (provided by java-gradle-plugin).
    // Codegen/schema/postgres run in a separate JVM via JavaExec, so they must NOT
    // be implementation deps — that would put entkt's Kotlin on Gradle's classloader
    // and cause kotlin-reflect version conflicts.
    testImplementation(project(":schema"))
    testImplementation(project(":codegen"))
    testImplementation(project(":postgres"))
    testImplementation(project(":runtime"))
    testImplementation(project(":migrations"))

    testImplementation("org.jetbrains.kotlin:kotlin-test-junit5")
    testImplementation(libs.junit.jupiter.engine)
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}

java {
    toolchain {
        languageVersion = JavaLanguageVersion.of(17)
    }
}

gradlePlugin {
    plugins {
        create("entkt") {
            id = "io.entkt"
            displayName = "EntKt"
            description = "Generate typed Kotlin entities and repositories from EntKt schemas"
            implementationClass = "entkt.gradle.EntktPlugin"
        }
        create("entkt-flyway") {
            id = "io.entkt.flyway"
            displayName = "EntKt Flyway"
            description = "Generate and validate Flyway migrations from EntKt schemas"
            implementationClass = "entkt.gradle.EntktFlywayPlugin"
        }
    }
}

// Embed the plugin version so the plugin can auto-add codegen dependencies
// at the matching version without hardcoding.
tasks.named<ProcessResources>("processResources") {
    val props = mapOf("version" to project.version.toString())
    inputs.properties(props)
    filesMatching("entkt-plugin.properties") {
        expand(props)
    }
}

tasks.named<Test>("test") {
    useJUnitPlatform()
    // Each test project applies the Kotlin plugin at this build's version.
    systemProperty("entkt.kotlinVersion", libs.versions.kotlin.asProvider().get())
}
