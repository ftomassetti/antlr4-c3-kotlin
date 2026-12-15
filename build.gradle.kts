import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.kotlin.jvm)
    antlr
    `java-library`
    `maven-publish`
}

group = "me.tomassetti.antlr4c3"
version = "0.3.0-SNAPSHOT"

// Single source of truth for the JVM target, defined in gradle/libs.versions.toml.
val jvmTargetVersion: String = libs.versions.jvmTarget.get()

repositories {
    mavenCentral()
}

dependencies {
    antlr(libs.antlr4)
    implementation(libs.antlr4.runtime)
    implementation(libs.kotlin.stdlib)

    testImplementation(libs.kotlin.test.junit5)
    testImplementation(libs.junit.jupiter)
    testRuntimeOnly(libs.junit.platform.launcher)
}

java {
    sourceCompatibility = JavaVersion.toVersion(jvmTargetVersion)
    targetCompatibility = JavaVersion.toVersion(jvmTargetVersion)
    withSourcesJar()
}

kotlin {
    compilerOptions {
        jvmTarget = JvmTarget.fromTarget(jvmTargetVersion)
    }
}

tasks.withType<JavaCompile>().configureEach {
    options.release = jvmTargetVersion.toInt()
}

tasks.register("version") {
    val projectVersion = project.version.toString()
    doLast {
        println("Version $projectVersion")
    }
}

tasks.generateTestGrammarSource {
    packageName = "me.tomassetti.antlr4c3"
    outputDirectory = file("build/generated-src/antlr/test")
}

sourceSets {
    test {
        java {
            srcDir("build/generated-src/antlr/test")
        }
        kotlin {
            srcDir("src/test/kotlin")
        }
    }
}

tasks.compileTestJava {
    dependsOn(tasks.generateTestGrammarSource)
}

tasks.named("sourcesJar") {
    dependsOn(tasks.generateGrammarSource)
}

tasks.compileTestKotlin {
    dependsOn(tasks.generateTestGrammarSource)
}

tasks.test {
    useJUnitPlatform()
}

publishing {
    publications {
        create<MavenPublication>("mavenJava") {
            from(components["java"])
            pom {
                name = "antlr4-c3-kotlin"
                description = "ANTLR4-C3 provides autocompletion for ANTLR4 projects"
                url = "https://github.com/ftomassetti/antlr4-c3-kotlin"

                scm {
                    connection = "scm:git:https://github.com/ftomassetti/antlr4-c3-kotlin.git"
                    developerConnection = "scm:git:git@github.com:ftomassetti/antlr4-c3-kotlin.git"
                    url = "https://github.com/ftomassetti/antlr4-c3-kotlin.git"
                }

                licenses {
                    license {
                        name = "The MIT License (MIT)"
                        url = "http://opensource.org/licenses/MIT"
                        distribution = "repo"
                    }
                }

                developers {
                    developer {
                        id = "ftomassetti"
                        name = "Federico Tomassetti"
                        email = "federico@tomassetti.me"
                    }
                }
            }
        }
    }
}
