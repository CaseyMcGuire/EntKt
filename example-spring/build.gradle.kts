plugins {
    alias(libs.plugins.kotlin.jvm)
    id("org.springframework.boot") version "3.4.4"
    id("io.spring.dependency-management") version "1.1.7"
    kotlin("plugin.spring") version "2.0.21"
}

repositories {
    mavenCentral()
}

// Spring Boot's BOM pins Testcontainers core to 1.x; this project uses 2.x.
// Override Spring's managed version so the whole classpath stays on 2.x.
ext["testcontainers.version"] = libs.versions.testcontainers.get()

// Classpath for running codegen and migration planning.
val codegenRunner: Configuration by configurations.creating

dependencies {
    implementation(project(":schema"))
    implementation(project(":runtime"))
    implementation(project(":postgres"))
    implementation(project(":migrations"))
    implementation(project(":example-spring:schema"))
    // Explorer adapters are generated below (GenerateMain generateEntExplorer arg = true);
    // ent-explorer-spring auto-mounts the EntExplorer bean declared in
    // EntExplorerConfig — no hand-written controller needed.
    implementation(project(":ent-explorer-core"))
    implementation(project(":ent-explorer-spring"))

    implementation("org.springframework.boot:spring-boot-starter-web")
    implementation("org.springframework.boot:spring-boot-starter-jdbc")
    implementation("org.flywaydb:flyway-core")
    implementation("org.flywaydb:flyway-database-postgresql")
    implementation("org.postgresql:postgresql")
    implementation("com.fasterxml.jackson.module:jackson-module-kotlin")

    codegenRunner(project(":example-spring:schema"))
    codegenRunner(project(":codegen"))
    codegenRunner(project(":postgres"))
    codegenRunner(project(":flyway"))

    testImplementation("org.springframework.boot:spring-boot-starter-test")
    testImplementation(libs.testcontainers.postgresql)
    testImplementation(libs.testcontainers.junit.jupiter)
    // Publishes test containers on 127.0.0.1 only, so another local listener cannot shadow them.
    testRuntimeOnly(project(":testcontainers-loopback"))
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}

val generatedDir = layout.buildDirectory.dir("generated/entkt")

val generateEntkt = tasks.register<JavaExec>("generateEntkt") {
    group = "entkt"
    description = "Runs entkt codegen against the example schemas"
    classpath = codegenRunner
    mainClass.set("entkt.codegen.GenerateMainKt")
    args(
        "example.ent", // packageName
        generatedDir.get().asFile.absolutePath, // outputDir
        "example.spring.auth.AppViewer", // viewerType
        "kotlinx", // jsonMapper
        "true", // generateEntExplorer
    )
    outputs.dir(generatedDir)
    inputs.files(project(":example-spring:schema").fileTree("src/main/kotlin"))
}

sourceSets {
    main {
        kotlin.srcDir(generateEntkt.map { generatedDir })
    }
}

tasks.named("compileKotlin") {
    dependsOn(generateEntkt)
}

tasks.register<JavaExec>("generateFlywayMigration") {
    group = "entkt"
    description = "Generate next Flyway migration by diffing shadow DB against schemas"
    classpath = codegenRunner
    mainClass.set("entkt.flyway.FlywayMainKt")
    args("generate", project.projectDir.resolve("db/migrations").absolutePath)
    args("--description=${project.findProperty("description") ?: "migration"}")
    args("--manual-mode=${project.findProperty("manualMode") ?: "FAIL"}")
}

tasks.register<JavaExec>("validateFlywayMigrations") {
    group = "entkt"
    description = "Check for schema drift between Flyway migrations and entkt schemas"
    classpath = codegenRunner
    mainClass.set("entkt.flyway.FlywayMainKt")
    args("validate", project.projectDir.resolve("db/migrations").absolutePath)
}

tasks.register<JavaExec>("validateEntSchemas") {
    group = "entkt"
    description = "Validate entkt schema graph"
    classpath = codegenRunner
    mainClass.set("entkt.postgres.InspectMainKt")
    args("validate")
}

tasks.register<JavaExec>("explainEntSchemas") {
    group = "entkt"
    description = "Print the resolved relational shape of all entkt schemas"
    classpath = codegenRunner
    mainClass.set("entkt.postgres.InspectMainKt")
    val format = project.providers.gradleProperty("format").getOrElse("text")
    val cliArgs = mutableListOf("explain", "--format=$format")
    val filter = project.providers.gradleProperty("filter").orNull
    if (filter != null) cliArgs.add("--filter=$filter")
    args(cliArgs)
}

springBoot {
    mainClass.set("example.spring.ApplicationKt")
}

java {
    toolchain {
        languageVersion = JavaLanguageVersion.of(17)
    }
}

tasks.named<Test>("test") {
    useJUnitPlatform()
}
