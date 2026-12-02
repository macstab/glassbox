plugins {
    id("glassbox.java-conventions")
}

description = "Compiler-independent logic shared by the Eclipse and javac compiler agents: policy caching, " +
    "cached reflective lookups and the shape of the access decisions."

dependencies {
    api(project(":glassbox-rules"))
    implementation(libs.asm)
}
