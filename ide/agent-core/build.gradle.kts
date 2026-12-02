plugins {
    id("glassbox.java-conventions")
}

description = "Compiler-independent logic shared by the Eclipse and javac compiler agents: policy caching, " +
    "cached reflective lookups and the shape of the access decisions."

dependencies {
    api(project(":glassbox-rules"))
    implementation(libs.asm)
}

// HookLoader references ASM, which the agents relocate: the coverage report analyses the shaded
// copy the Eclipse agent's tests run (ide/jdt) only, and JaCoCo refuses two different classes with one
// name in one report.
extra["coverageClasses"] = sourceSets.main.map { main ->
    main.output.classesDirs.asFileTree.matching { exclude("com/macstab/glassbox/agent/HookLoader*.class") }
}
