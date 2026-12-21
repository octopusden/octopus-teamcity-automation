import org.jetbrains.kotlin.gradle.tasks.KotlinCompile

plugins {
    `maven-publish`
}

tasks.withType<KotlinCompile>().configureEach {
    // A provider compiled before getBasicCredentials existed lacks that method. Real JVM default methods keep
    // such a provider working, while DefaultImpls stay for Kotlin callers compiled against older versions.
    compilerOptions.freeCompilerArgs.add("-Xjvm-default=all-compatibility")
}

// The module targets Java 8 while the root sets source 21, which javac rejects, so match the source for the Java test.
tasks.named<JavaCompile>("compileTestJava") {
    sourceCompatibility = JavaVersion.VERSION_1_8.toString()
}

dependencyManagement {
    imports {
        mavenBom("io.github.openfeign:feign-bom:${properties["openfeign.version"]}")
    }
}

dependencies {
    api(project(":common"))
    api("io.github.openfeign:feign-httpclient")
    api("io.github.openfeign:feign-jackson")
    api("io.github.openfeign:feign-slf4j")
    api("org.apache.httpcomponents:httpclient:4.5.13")
    api("com.fasterxml.jackson.module:jackson-module-kotlin")
    api("com.fasterxml.jackson.core:jackson-databind")
}

dependencies {
    testImplementation("org.junit.jupiter:junit-jupiter")
    // Gradle no longer puts the JUnit Platform launcher on the test runtime classpath itself.
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}
