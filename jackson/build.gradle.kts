plugins {
    alias(libs.plugins.kotlin.jvm)
    `java-library`
    alias(libs.plugins.maven.publish)
    alias(libs.plugins.dokka)
}

repositories {
    mavenCentral()
}

dependencies {
    // JsonColumnCodec / JsonColumnMetadata live in the runtime driver package.
    api(project(":runtime"))
    // ObjectMapper appears in JacksonJsonCodec's public constructor.
    api(libs.jackson.databind)
    // KType.javaType (kotlin.reflect.jvm) for building Jackson JavaTypes.
    implementation(kotlin("reflect"))

    testImplementation("org.jetbrains.kotlin:kotlin-test-junit5")
    testImplementation(libs.junit.jupiter.engine)
    // Kotlin data classes need the Jackson Kotlin module; the codec takes the
    // caller's configured ObjectMapper, so this is a test-only dependency.
    testImplementation(libs.jackson.module.kotlin)
    // Container-backed round-trip through the real Postgres driver.
    testImplementation(project(":postgres"))
    testImplementation(libs.postgresql)
    testImplementation(libs.testcontainers.postgresql)
    testImplementation(libs.testcontainers.junit.jupiter)
    // Publishes test containers on 127.0.0.1 only, so another local listener cannot shadow them.
    testRuntimeOnly(project(":testcontainers-loopback"))
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}

java {
    toolchain {
        languageVersion = JavaLanguageVersion.of(17)
    }
}

tasks.named<Test>("test") {
    useJUnitPlatform()
}
