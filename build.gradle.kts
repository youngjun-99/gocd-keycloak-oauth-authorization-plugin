import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import java.security.MessageDigest

plugins {
    kotlin("jvm") version "2.4.21"
}

group = "cd.go"
version = "4.0.0"

// The newest GoCD the plugin is built against and end-to-end tested with. Override with -PgocdVersion=...
val gocdVersion = providers.gradleProperty("gocdVersion").getOrElse("26.2.0")
val keycloakVersion = providers.gradleProperty("keycloakVersion").getOrElse("26.8.4")

val pluginProperties = mapOf(
    "id" to "cd.go.authorization.keycloak",
    "name" to "Keycloak oauth authorization plugin",
    "version" to version.toString(),
    // First release that round-trips `auth_session`, which the plugin needs to validate `state`.
    "goCdVersion" to "23.2.0",
    "description" to "Keycloak oauth authorization plugin for GoCD",
    "vendorName" to "youngjun-99",
    "vendorUrl" to "https://github.com/youngjun-99/gocd-keycloak-oauth-authorization-plugin",
)

repositories {
    mavenCentral()
}

val e2eTest = sourceSets.create("e2eTest")

dependencies {
    val pluginApi = "cd.go.plugin:go-plugin-api:26.2.0"

    compileOnly(pluginApi)
    implementation("com.google.code.gson:gson:2.15.0")
    implementation("com.squareup.okhttp3:okhttp:5.5.1")

    testImplementation(pluginApi)
    testImplementation(platform("org.junit:junit-bom:6.1.3"))
    testImplementation("org.junit.jupiter:junit-jupiter")
    testImplementation("org.assertj:assertj-core:3.27.7")
    testImplementation("com.squareup.okhttp3:mockwebserver3:5.5.1")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")

    e2eTest.implementationConfigurationName(platform("org.junit:junit-bom:6.1.3"))
    e2eTest.implementationConfigurationName("org.junit.jupiter:junit-jupiter")
    e2eTest.implementationConfigurationName("org.assertj:assertj-core:3.27.7")
    e2eTest.implementationConfigurationName("com.google.code.gson:gson:2.15.0")
    e2eTest.implementationConfigurationName("org.testcontainers:testcontainers-selenium:2.0.5")
    e2eTest.implementationConfigurationName("org.seleniumhq.selenium:selenium-java:4.55.0")
    e2eTest.runtimeOnlyConfigurationName("org.junit.platform:junit-platform-launcher")
    e2eTest.runtimeOnlyConfigurationName("org.slf4j:slf4j-simple:2.0.17")
}

kotlin {
    compilerOptions {
        jvmTarget = JvmTarget.JVM_17
        freeCompilerArgs.add("-Xjdk-release=17")
        allWarningsAsErrors = true
    }
}

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

tasks.processResources {
    inputs.properties(pluginProperties)
    filesMatching("plugin.xml") {
        expand(pluginProperties)
    }
}

tasks.jar {
    isPreserveFileTimestamps = false
    isReproducibleFileOrder = true

    // GoCD puts every jar found under lib/ on the plugin's class path.
    into("lib") {
        from(configurations.runtimeClasspath)
    }

    manifest {
        attributes(
            "Go-Version" to pluginProperties.getValue("goCdVersion"),
            "Plugin-Revision" to version,
            "Implementation-Title" to pluginProperties.getValue("name"),
            "Implementation-Version" to version,
        )
    }

    val checksums = mapOf("MD5" to "MD5", "SHA-1" to "SHA1", "SHA-256" to "SHA-256")
    val jarFile = archiveFile
    checksums.values.forEach { suffix -> outputs.file(destinationDirectory.file(archiveFileName.map { "$it.$suffix" })) }
    doLast {
        val file = jarFile.get().asFile
        checksums.forEach { (algorithm, suffix) ->
            val digest = MessageDigest.getInstance(algorithm).digest(file.readBytes()).joinToString("") { "%02x".format(it) }
            File("${file.path}.$suffix").writeText("$digest  ${file.name}\n")
        }
    }
}

tasks.withType<Test>().configureEach {
    useJUnitPlatform()
    testLogging {
        events("passed", "skipped", "failed")
        exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL
    }
}

tasks.register<Test>("e2eTest") {
    description = "Logs in to a real GoCD server through a real Keycloak with a real browser (needs Docker)."
    group = LifecycleBasePlugin.VERIFICATION_GROUP
    testClassesDirs = e2eTest.output.classesDirs
    classpath = e2eTest.runtimeClasspath
    shouldRunAfter(tasks.test)

    val pluginJar = tasks.jar.flatMap { it.archiveFile }
    val reports = layout.buildDirectory.dir("reports/e2e")
    inputs.file(pluginJar).withPropertyName("pluginJar")
    outputs.dir(reports)
    // The outcome also depends on Docker and the images, so never treat it as up to date.
    outputs.upToDateWhen { false }

    systemProperty("e2e.gocdVersion", gocdVersion)
    systemProperty("e2e.keycloakVersion", keycloakVersion)
    systemProperty("e2e.pluginVersion", version)
    doFirst {
        reports.get().asFile.deleteRecursively()
        systemProperty("e2e.pluginJar", pluginJar.get().asFile.path)
        systemProperty("e2e.reports", reports.get().asFile.path)
    }
}
