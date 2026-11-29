plugins {
    id("glassbox.java-conventions")
    id("glassbox.publishing")
}

description = "javac plugin: reports GlassBox rule violations at the source line, during compilation."

dependencies {
    implementation(project(":glassbox-rules"))
    testImplementation(project(":glassbox-annotation"))
    testImplementation(project(":glassbox-api"))
}
