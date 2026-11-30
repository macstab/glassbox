plugins {
    base
    jacoco
}

description = "GlassBox – test-only access to private members, without reflection."

// Coverage of all modules together: a module's code is also exercised by the tests of the modules
// that use it (the rule engine by the compiler plugin, the fix engine by the NetBeans hints).
// Modules whose tests run a shaded jar name its classes in "coverageClasses".
val coverageReport = tasks.register<JacocoReport>("coverageReport") {
    description = "Reports the test coverage of all modules together (build/reports/coverage)."
    group = LifecycleBasePlugin.VERIFICATION_GROUP
    reports {
        html.required = true
        html.outputLocation = layout.buildDirectory.dir("reports/coverage/html")
        csv.required = true
        csv.outputLocation = layout.buildDirectory.file("reports/coverage/coverage.csv")
        xml.required = false
    }
}
subprojects {
    val module = this
    pluginManager.withPlugin("jacoco") {
        afterEvaluate {
            coverageReport.configure {
                dependsOn(module.tasks.named("test"))
                executionData.from(
                    module.layout.buildDirectory.dir("jacoco").map { dir ->
                        module.fileTree(dir).include("*.exec")
                    },
                )
                val main = module.the<SourceSetContainer>()["main"]
                sourceDirectories.from(main.allJava.srcDirs)
                classDirectories.from(
                    if (module.extra.has("coverageClasses")) module.extra["coverageClasses"] else main.output.classesDirs,
                )
            }
        }
    }
}
