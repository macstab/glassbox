// Publication of the library modules and the Gradle plugin (RELEASE.md).
//
// Every publish lands in build/staging-deploy, so the release workflow attests the very files it
// deployed. GitHub Packages is added when its credentials are present. Maven Central (OSSRH) is
// added when ossrhUsername / ossrhPassword are present, which only the owner's local
// ~/.gradle/gradle.properties has: CI never stages to Central. The staged uploads go to the Central
// Portal with the root project's releaseToCentral task (RELEASE.md).
// The `local` repository (build/local-repo) only feeds the Maven plugin build and its integration tests.
plugins {
    `java-library`
    `maven-publish`
    signing
}

val repositoryUrl = "https://github.com/macstab/glassbox"

publishing {
    publications {
        // java-gradle-plugin creates its own publication (pluginMaven) and the plugin markers; the
        // NetBeans module publishes its NBM, not the module jar (ide/netbeans/build.gradle.kts).
        if (!plugins.hasPlugin("java-gradle-plugin") && path != ":glassbox-netbeans") {
            create<MavenPublication>("mavenJava") {
                from(components["java"])
            }
        }
        withType<MavenPublication>().configureEach {
            pom {
                name = project.name
                description = provider { project.description }
                url = repositoryUrl
                licenses {
                    license {
                        name = "Apache License 2.0"
                        url = "https://www.apache.org/licenses/LICENSE-2.0"
                    }
                }
                developers {
                    developer {
                        id = "cschnapka"
                        name = "Christian Schnapka"
                        email = "christian.schnapka@macstab.com"
                        organization = "Macstab GmbH"
                        organizationUrl = "https://macstab.com"
                    }
                }
                scm {
                    connection = "scm:git:$repositoryUrl.git"
                    developerConnection = "scm:git:ssh://git@github.com/macstab/glassbox.git"
                    url = repositoryUrl
                }
            }
        }
    }
    repositories {
        maven {
            name = "local"
            url = uri(rootProject.layout.buildDirectory.dir("local-repo"))
        }
        maven {
            name = "Staging"
            url = uri(rootProject.layout.buildDirectory.dir("staging-deploy"))
        }
        val githubActor = providers.environmentVariable("GITHUB_ACTOR").orElse(providers.gradleProperty("gpr.user"))
        val githubToken = providers.environmentVariable("GITHUB_TOKEN").orElse(providers.gradleProperty("gpr.token"))
        if (githubActor.isPresent && githubToken.isPresent) {
            maven {
                name = "GitHubPackages"
                url = uri("https://maven.pkg.github.com/macstab/glassbox")
                credentials {
                    username = githubActor.get()
                    password = githubToken.get()
                }
            }
        }
        val ossrhUsername = providers.gradleProperty("ossrhUsername")
        val ossrhPassword = providers.gradleProperty("ossrhPassword")
        if (ossrhUsername.isPresent && ossrhPassword.isPresent) {
            maven {
                name = "OSSRH"
                url = uri("https://ossrh-staging-api.central.sonatype.com/service/local/staging/deploy/maven2/")
                credentials {
                    username = ossrhUsername.get()
                    password = ossrhPassword.get()
                }
            }
        }
    }
}

// A release is signed with an in-memory key (signingKey / signingPassword, ASCII-armoured; the
// release workflow passes them as ORG_GRADLE_PROJECT_* variables) or with the key ring named by
// signing.keyId / signing.password / signing.secretKeyRingFile. Snapshots are not signed.
val signingKey = providers.gradleProperty("signingKey").orNull?.takeIf { it.isNotBlank() }
val signingPassword = providers.gradleProperty("signingPassword").orNull.orEmpty()
val keyRing = listOf("signing.keyId", "signing.password", "signing.secretKeyRingFile")
    .all { providers.gradleProperty(it).isPresent }
val signed = signingKey != null || keyRing
val snapshot = version.toString().endsWith("SNAPSHOT")

signing {
    if (signingKey != null) {
        useInMemoryPgpKeys(signingKey, signingPassword)
    }
    if (signed) {
        sign(publishing.publications)
    }
}

tasks.withType<Sign>().configureEach {
    val release = !snapshot
    onlyIf("a release, not a snapshot") { release }
}

// A release is published signed or not at all: an unsigned release is refused for every repository
// that leaves the build (staging, GitHub Packages, Maven Central) before anything is uploaded. The
// `local` repository of the integration tests and publishToMavenLocal are not refused.
tasks.withType<PublishToMavenRepository>().configureEach {
    val release = !snapshot
    val unsigned = !signed
    val releaseVersion = version.toString()
    val internal = name.endsWith("ToLocalRepository")
    doFirst {
        if (release && unsigned && !internal) {
            throw GradleException(
                "Release $releaseVersion must be signed: set signingKey and signingPassword, " +
                    "or signing.keyId, signing.password and signing.secretKeyRingFile (RELEASE.md).",
            )
        }
    }
}
