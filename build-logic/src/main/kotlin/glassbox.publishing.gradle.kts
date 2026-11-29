// Publication of the library modules. Publishing to Maven Central is prepared, never executed by the
// build itself; the `local` repository is used by the Maven plugin builds and their integration tests.
plugins {
    `java-library`
    `maven-publish`
}

publishing {
    publications {
        create<MavenPublication>("mavenJava") {
            from(components["java"])
            pom {
                name = project.name
                description = provider { project.description }
                url = "https://github.com/macstab/glassbox"
                licenses {
                    license {
                        name = "Apache-2.0"
                        url = "https://www.apache.org/licenses/LICENSE-2.0.txt"
                    }
                }
                developers {
                    developer {
                        id = "nolem"
                        name = "Christian Schnapka"
                        organization = "Macstab GmbH"
                    }
                }
                scm {
                    connection = "scm:git:https://github.com/macstab/glassbox.git"
                    url = "https://github.com/macstab/glassbox"
                }
            }
        }
    }
    repositories {
        maven {
            name = "local"
            url = uri(rootProject.layout.buildDirectory.dir("local-repo"))
        }
    }
}
