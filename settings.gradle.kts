pluginManagement {
    includeBuild("build-logic")
    repositories {
        gradlePluginPortal()
        mavenCentral()
    }
}

plugins {
    id("org.gradle.toolchains.foojay-resolver-convention") version "1.0.0"
}

dependencyResolutionManagement {
    repositoriesMode = RepositoriesMode.FAIL_ON_PROJECT_REPOS
    repositories {
        mavenCentral()
    }
}

rootProject.name = "glassbox"

include(
    "glassbox-annotation",
    "glassbox-api",
    "glassbox-rules",
    "glassbox-core",
    "glassbox-javac",
    "glassbox-gradle-plugin",
    "glassbox-maven-plugin",
    "glassbox-jdt",
    "glassbox-jdt-fixes",
    "glassbox-eclipse",
    "glassbox-jdtls",
    "glassbox-agent-core",
    "glassbox-javac-agent",
    "glassbox-netbeans",
)

// The Eclipse JDT agent lives next to the IntelliJ plugin.
project(":glassbox-jdt").projectDir = file("ide/jdt")
// The quick fixes and the reflection rewrite on the Eclipse DOM, shared by Eclipse and VS Code.
project(":glassbox-jdt-fixes").projectDir = file("ide/jdt-fixes")
// The Eclipse plugin: quick fixes, quick assists and the agent setup, as an OSGi bundle.
project(":glassbox-eclipse").projectDir = file("ide/eclipse")
// The extension bundle of the Java language server, for the code actions of the VS Code extension.
project(":glassbox-jdtls").projectDir = file("ide/jdtls")
// Compiler-independent logic shared by the Eclipse and javac agents: policy caching, reflective
// lookups and the shape of the access decisions.
project(":glassbox-agent-core").projectDir = file("ide/agent-core")
// The javac agent for NetBeans (nb-javac) and other javac based editors.
project(":glassbox-javac-agent").projectDir = file("ide/javac-agent")
// The NetBeans plugin: quick fixes, the reflection rewrite and the agent setup.
project(":glassbox-netbeans").projectDir = file("ide/netbeans")
