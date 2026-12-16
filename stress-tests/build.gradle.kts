plugins {
    scala
    kotlin("jvm") version "2.4.21"
    id("io.gatling.gradle") version "3.17.0"
}

repositories {
    mavenCentral()
}

java {
    toolchain {
        languageVersion.set(JavaLanguageVersion.of(21))
    }
}

kotlin {
    jvmToolchain(21)
}

dependencies {
    gatling("io.gatling.highcharts:gatling-charts-highcharts:3.17.0")
    gatling("io.gatling:gatling-test-framework:3.17.0")
    
    // JSON processing
    implementation("com.fasterxml.jackson.core:jackson-core:2.23.1")
    implementation("com.fasterxml.jackson.core:jackson-databind:2.23.1")
    implementation("com.fasterxml.jackson.module:jackson-module-scala_2.13:2.23.1")
    implementation("com.fasterxml.jackson.module:jackson-module-kotlin:2.23.1")
    
    // Add Scala Jackson dependency to Gatling classpath
    gatling("com.fasterxml.jackson.module:jackson-module-scala_2.13:2.23.1")
    
    // HTTP client for setup
    implementation("com.squareup.okhttp3:okhttp:5.5.1")

    // The Java sidecar executes the real SDK through the local composite build.
    implementation("io.github.manorfm:totoggle_java:1.0.0")

    testImplementation("org.junit.jupiter:junit-jupiter:6.1.3")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
    testImplementation("com.squareup.okhttp3:mockwebserver:5.5.1")
    testImplementation("org.assertj:assertj-core:3.27.7")
}

tasks.test {
    useJUnitPlatform()
}

gatling {
    gatlingVersion = "3.17.0"
    includeMainOutput = true
    includeTestOutput = true
    scalaVersion = "2.13.18"
}

tasks.register<JavaExec>("setupTestData") {
    group = "stress-tests"
    description = "Setup test data (applications and toggles) for stress testing"
    classpath = sourceSets.main.get().runtimeClasspath
    mainClass.set("setup.TestDataSetup")
}

tasks.register<JavaExec>("runStressTest") {
    group = "stress-tests"
    description = "Run complete stress test suite"
    dependsOn("setupTestData")
    finalizedBy("gatlingRun")
}

tasks.register<JavaExec>("runJavaSdkSidecar") {
    group = "stress-tests"
    description = "Run the loopback-only Java SDK evaluation sidecar for Gatling"
    classpath = sourceSets.main.get().runtimeClasspath
    mainClass.set("sidecar.java.JavaSdkSidecarMain")
}

tasks.register("cleanupTestData") {
    group = "stress-tests"
    description = "Cleanup test data after stress testing"
    doLast {
        println("Cleaning up test data...")
        // Add cleanup logic if needed
    }
}
