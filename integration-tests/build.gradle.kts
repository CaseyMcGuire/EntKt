plugins {
    alias(libs.plugins.kotlin.jvm)
}

repositories {
    mavenCentral()
}

val codegenRunner: Configuration by configurations.creating
val requiredOneCodegenRunner: Configuration by configurations.creating

dependencies {
    implementation(project(":schema"))
    implementation(project(":runtime"))
    implementation(project(":postgres"))
    implementation(project(":migrations"))
    implementation(project(":integration-tests:schema"))
    // Explorer adapters are generated below (GenerateMain generateEntExplorer arg = true).
    implementation(project(":ent-explorer-core"))

    codegenRunner(project(":integration-tests:schema"))
    codegenRunner(project(":codegen"))
    requiredOneCodegenRunner(project(path = ":integration-tests:schema", configuration = "requiredOneSchemas"))
    requiredOneCodegenRunner(project(":codegen"))

    testImplementation("org.jetbrains.kotlin:kotlin-test-junit5")
    testImplementation(libs.junit.jupiter.engine)
    testImplementation(libs.testcontainers.postgresql)
    testImplementation(libs.testcontainers.junit.jupiter)
    // Publishes test containers on 127.0.0.1 only, so another local listener cannot shadow them.
    testRuntimeOnly(project(":testcontainers-loopback"))
    testImplementation(libs.postgresql)
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}

val generatedDir = layout.buildDirectory.dir("generated/entkt")

val generateEntkt = tasks.register<JavaExec>("generateEntkt") {
    group = "entkt"
    description = "Runs entkt codegen against the integration-test schemas"
    classpath = codegenRunner
    mainClass.set("entkt.codegen.GenerateMainKt")
    args(
        "entkt.integrationtest.ent", // packageName
        generatedDir.get().asFile.absolutePath, // outputDir
        "entkt.integrationtest.TestViewer", // viewerType
        "kotlinx", // jsonMapper
        "true", // generateEntExplorer
    )
    outputs.dir(generatedDir)
    inputs.files(project(":integration-tests:schema").fileTree("src/main/kotlin"))
}

val requiredOneGeneratedDir = layout.buildDirectory.dir("generated/required-one-entkt")
val generateRequiredOneEntkt = tasks.register<JavaExec>("generateRequiredOneEntkt") {
    group = "entkt"
    description = "Generates an isolated client for required hasOne integration tests"
    classpath = requiredOneCodegenRunner
    mainClass.set("entkt.codegen.GenerateMainKt")
    args(
        "entkt.integrationtest.required.ent", // packageName
        requiredOneGeneratedDir.get().asFile.absolutePath, // outputDir
        "entkt.integrationtest.TestViewer", // viewerType
    )
    outputs.dir(requiredOneGeneratedDir)
    inputs.files(project(":integration-tests:schema").fileTree("src/requiredOne/kotlin"))
}

sourceSets {
    main {
        kotlin.srcDir(generateEntkt.map { generatedDir })
    }
    test {
        kotlin.srcDir(generateRequiredOneEntkt.map { requiredOneGeneratedDir })
    }
}

tasks.named("compileKotlin") {
    dependsOn(generateEntkt)
}

tasks.named("compileTestKotlin") {
    dependsOn(generateRequiredOneEntkt)
}

java {
    toolchain {
        languageVersion = JavaLanguageVersion.of(17)
    }
}

tasks.named<Test>("test") {
    useJUnitPlatform()
}
