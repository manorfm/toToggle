import com.vanniktech.maven.publish.JavadocJar
import com.vanniktech.maven.publish.KotlinJvm
import com.vanniktech.maven.publish.SourcesJar

plugins {
    kotlin("jvm") version "2.4.21"
    id("jacoco")
    // Applies maven-publish itself — applying it again separately caused a non-deterministic
    // task-ordering conflict with its own generated `plainJavadocJar` task.
    id("com.vanniktech.maven.publish") version "0.37.0"
}

group = "io.github.manorfm"
version = "2.0.0"

repositories {
    mavenCentral()
}

dependencies {
    // Kotlin
    implementation("org.jetbrains.kotlin:kotlin-stdlib")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-core:1.11.0")
    
    // HTTP Client
    implementation("com.squareup.okhttp3:okhttp:5.5.1")
    implementation("com.squareup.okhttp3:logging-interceptor:5.5.1")
    
    // JSON — Jackson 2.23 is the maintained 2.x line. Jackson 3 moved to tools.jackson
    // and would change the annotations on the published model types.
    implementation("com.fasterxml.jackson.module:jackson-module-kotlin:2.23.1")
    implementation("com.fasterxml.jackson.core:jackson-core:2.23.1")
    implementation("com.fasterxml.jackson.core:jackson-databind:2.23.1")
    
    // Logging
    implementation("org.slf4j:slf4j-api:2.0.20")
    implementation("ch.qos.logback:logback-classic:1.6.8")
    
    // Testing
    testImplementation("org.junit.jupiter:junit-jupiter:6.1.3")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
    testImplementation("org.mockito.kotlin:mockito-kotlin:6.4.0")
    testImplementation("com.squareup.okhttp3:mockwebserver:5.5.1")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.11.0")
    testImplementation("org.assertj:assertj-core:3.27.7")
}

tasks.test {
    useJUnitPlatform()
    finalizedBy(tasks.jacocoTestReport)
}

tasks.jacocoTestReport {
    dependsOn(tasks.test)
    reports {
        xml.required.set(true)
        html.required.set(true)
    }
}

jacoco {
    toolVersion = "0.8.16"
}

java {
    sourceCompatibility = JavaVersion.VERSION_21
    targetCompatibility = JavaVersion.VERSION_21
}

kotlin {
    jvmToolchain(21)
}

// Publishes to Maven Central via the Sonatype Central Portal. Credentials/signing key come from
// env vars the release workflow sets (ORG_GRADLE_PROJECT_mavenCentralUsername/Password,
// ORG_GRADLE_PROJECT_signingInMemoryKey/KeyPassword) — see .github/workflows/totoggle-java-release.yml.
mavenPublishing {
    coordinates(project.group.toString(), "totoggle_java", project.version.toString())

    // Owns sources/javadoc jar generation exclusively — java.withSourcesJar()/withJavadocJar()
    // must stay removed above, or Gradle produces two tasks writing the same jar with no
    // declared dependency between them (the "implicit dependency" validation failure this fixed).
    configure(
        KotlinJvm(
            javadocJar = JavadocJar.Javadoc(),
            sourcesJar = SourcesJar.Sources(),
        )
    )

    pom {
        name.set("ToToggle Java Client")
        description.set("Java/Kotlin client library for ToToggle feature flag service")
        url.set("https://github.com/manorfm/toToggle")

        licenses {
            license {
                name.set("ToToggle License 1.0")
                url.set("https://github.com/manorfm/toToggle/blob/main/LICENSE")
                comments.set("Apache License 2.0, plus a commercial-use attribution clause (see LICENSE).")
            }
        }

        developers {
            developer {
                id.set("manorfm")
                name.set("Manoel Medeiros")
                email.set("manoel.rodrigo@gmail.com")
            }
        }

        scm {
            url.set("https://github.com/manorfm/toToggle")
            connection.set("scm:git:git://github.com/manorfm/toToggle.git")
            developerConnection.set("scm:git:ssh://git@github.com/manorfm/toToggle.git")
        }
    }

    // automaticRelease=true: without it (the default), a publish uploads a "USER_MANAGED" bundle
    // to the Sonatype Central Portal that just sits there until a human logs into
    // central.sonatype.com and clicks Publish — v1.0.0 and v2.0.0 were both silently stuck this
    // way (confirmed live: search.maven.org has zero results for either). The release workflow's
    // own comment already claimed this step "runs on every tag push" with no manual step implied.
    publishToMavenCentral(automaticRelease = true)
    signAllPublications()
}

// Workaround for a task-ordering gap in com.vanniktech.maven.publish 0.37.0 under Gradle 9:
// `generateMetadataFileForMavenPublication` reads `plainJavadocJar`'s output without the plugin
// declaring that dependency itself, which Gradle's stricter validation now rejects outright
// (this isn't the documented withJavadocJar()-on-java{} conflict — that was already removed
// above). Declaring it here directly is Gradle's own suggested fix for this exact error.
tasks.matching { it.name == "generateMetadataFileForMavenPublication" }.configureEach {
    dependsOn(tasks.named("plainJavadocJar"))
}
