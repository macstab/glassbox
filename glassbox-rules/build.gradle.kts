plugins {
    id("glassbox.java-conventions")
    id("glassbox.publishing")
}

description = "Neutral element model and rule engine shared by the transformer, the javac plugin and IDE plugins."

// The javac plugin brings this jar onto the compile classpath of every project; Spring Boot's
// repackager leaves jars of this type out of BOOT-INF/lib.
tasks.jar {
    manifest {
        attributes("Spring-Boot-Jar-Type" to "annotation-processor")
    }
}
