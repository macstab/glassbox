plugins {
    id("glassbox.java-conventions")
}

description = "javac plugin: reports GlassBox rule violations at the source line, during compilation."

dependencies {
    implementation(project(":glassbox-rules"))
    testImplementation(project(":glassbox-annotation"))
}
