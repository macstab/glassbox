plugins {
    id("glassbox.java-conventions")
}

description = "Quick fixes and the reflection rewrite of GlassBox on the Eclipse Java DOM (Eclipse, VS Code)."

dependencies {
    api(project(":glassbox-rules"))
    // Provided by Eclipse and by the Java language server of VS Code at runtime.
    compileOnly(libs.jdt.core)
    testImplementation(libs.jdt.core)
}

// The Eclipse platform runs on Java 21 and newer; so does this module.
tasks.withType<JavaCompile>().configureEach {
    options.release = 21
}
tasks.matching { it.name == "testJdk17" }.configureEach {
    enabled = false
}

// The reader of the golden cases' expected.txt, shared with the IntelliJ and NetBeans tests.
sourceSets.test {
    java.srcDir(rootDir.resolve("ide/golden/support"))
}

tasks.withType<Test>().configureEach {
    systemProperty("glassbox.goldenDeclarations", rootDir.resolve("ide/golden/declarations").absolutePath)
    systemProperty("glassbox.goldenReflection", rootDir.resolve("ide/golden/reflection").absolutePath)
    systemProperty("glassbox.goldenAttributes", rootDir.resolve("ide/golden/attributes").absolutePath)
}
