plugins {
    id("glassbox.java-conventions")
}

description = "Bytecode transformer: opens @GlassBox elements in a copy of the compiled classes."

dependencies {
    api(project(":glassbox-rules"))
    implementation(libs.asm)
    testImplementation(project(":glassbox-annotation"))
    testImplementation(libs.asm.util)
    testImplementation(libs.asm.tree)
}
