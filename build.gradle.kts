import com.vanniktech.maven.publish.JavadocJar
import com.vanniktech.maven.publish.KotlinJvm
import com.vanniktech.maven.publish.SourcesJar
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.kotlin.jvm)
    antlr
    `java-library`
    alias(libs.plugins.dokka.javadoc)
    alias(libs.plugins.maven.publish)
    alias(libs.plugins.release)
}

group = "me.tomassetti.antlr4c3"
// The version is defined in gradle.properties, where the release plugin updates it.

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

// The antlr plugin makes `api` extend `antlr`, which would leak the ANTLR tool into the published POM.
// The library only needs antlr4-runtime at runtime.
configurations.api {
    setExtendsFrom(extendsFrom.filter { it.name != "antlr" })
}

java {
    sourceCompatibility = JavaVersion.toVersion(jvmTargetVersion)
    targetCompatibility = JavaVersion.toVersion(jvmTargetVersion)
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

tasks.compileTestKotlin {
    dependsOn(tasks.generateTestGrammarSource)
}

tasks.test {
    useJUnitPlatform()
}

mavenPublishing {
    configure(
        KotlinJvm(
            javadocJar = JavadocJar.Dokka(tasks.dokkaGeneratePublicationJavadoc),
            sourcesJar = SourcesJar.Sources(),
        ),
    )
    coordinates(project.group.toString(), "antlr4-c3-kotlin", project.version.toString())

    // Upload to the Central Portal; credentials come from the mavenCentralUsername and
    // mavenCentralPassword Gradle properties. publishToMavenCentral only uploads the deployment, while
    // publishAndReleaseToMavenCentral (used by the release task below) also releases it.
    publishToMavenCentral()

    // Sign only when a key is provided, so local builds and CI do not need one.
    if (providers.gradleProperty("signingInMemoryKey").isPresent) {
        signAllPublications()
    }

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

// The sources jar task is registered by configure(KotlinJvm(...)) above.
tasks.named("sourcesJar") {
    dependsOn(tasks.generateGrammarSource)
}

// `./gradlew release` (net.researchgate.release) removes -SNAPSHOT from gradle.properties, then runs
// the build in a nested Gradle build, which reads the release version afresh, so the published
// coordinates do not carry -SNAPSHOT. Afterwards it commits, tags and pushes the release and moves to
// the next -SNAPSHOT version.
release {
    tagTemplate = "v\${version}"
    buildTasks = listOf("build")
    git {
        requireBranch = "master"
        pushToRemote = "origin"
    }
}

// Publish the release version to Maven Central and release the deployment, as part of the release build.
tasks.afterReleaseBuild {
    dependsOn("publishAndReleaseToMavenCentral")
}
