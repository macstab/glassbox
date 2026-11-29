# Release safety

GlassBox must never change what you ship. This page describes how that is guaranteed and how every build proves
it.

## Structure

The opened classes are written to their own directory, which is never an output of the main source set:

| | Gradle | Maven |
|---|---|---|
| Compiler output | `build/classes/java/main` | `target/classes` |
| Opened classes | `build/glassbox/classes/main` | `target/glassbox-classes` |
| Opened dependency copies (`@GlassBoxFor`) | `build/glassbox/libraries/<suite>` | `target/glassbox/libraries` |

Nothing is ever written into the compiler output, into `target/test-classes` or into a dependency. A jar or class
directory with a class declared by `@GlassBoxFor` is copied; the original stays untouched.

### Who sees the opened classes

**Gradle:** only the compile and test tasks of the configured suites (`suites`, default `test`). Their classpath
gets the opened classes first; the main class directories and the main jar are removed from it, and dependency
entries opened with `@GlassBoxFor` are replaced by their copies. `jar`, sources
and javadoc jars, publications, `testFixtures` and other projects of the build keep using the compiler output.

**Maven:** the build extension switches `project.build.outputDirectory` to the opened classes, and the files of
dependencies opened with `@GlassBoxFor` to their copies, only for the duration of `testCompile`, Surefire,
Failsafe and the JaCoCo report goals, and restores it right after each of
them, also when they fail. Other goals, other reactor modules and `jar`, `install`, `deploy` always see
`target/classes`, even if the build stops in the middle. The state is kept per mojo execution, so parallel builds
are safe.

## Verification on every build

`verifyGlassBoxNoLeak` (Gradle, part of `check` and run before every `publish*`) and `glassbox:verify` (Maven,
`verify` phase) read every class in every produced archive:

1. An entry identical to an opened class is a leak. Opened classes of dependency copies count as well.
2. An entry with the name of an opened class whose access flags are wider than in the compiler output is a leak.
   This catches copies that were repackaged or relocated.
3. In the main jar, every class must be byte-identical to the compiler output. `module-info.class` is excluded,
   because packaging tools add attributes to it (for example `maven-jar-plugin` adds `ModulePackages`); GlassBox
   never changes it.

Checked archives: Gradle checks every `Jar` task of the project (including `bootJar`, `shadowJar`, `war` and
custom ones); Maven checks the main artifact and every attached archive. Entries below `BOOT-INF/classes/` and
`WEB-INF/classes/` are compared by their class path. Files that are not zip archives, such as Maven 4's consumer
POM, are skipped.

A leak fails the build with `GB0601`, naming the archive and the entry:

```
[GB0601] shop-1.0.0-leaky.jar!/com/acme/shop/PriceCalculator.class:
  the artifact contains the GlassBox-opened version of com/acme/shop/PriceCalculator.class
```

Turning the failure off requires `failOnLeak = false`, which logs `GB0602` on every build.

## Tests of the guarantees

| Test | What it proves |
|---|---|
| Golden release test (Gradle TestKit, Maven) | every example builds byte-identical main, sources and javadoc jars with and without GlassBox |
| Leak tests (Gradle, Maven) | a jar that packages the opened classes fails the build |
| `@GlassBoxFor` tests (Gradle, Maven) | the tests run against the opened copy of another module, whose jar stays identical to its compiler output |
| Reactor test (Maven), multi-module example (Gradle) | other modules see the original classes, also after `mvn test-compile` |
| javac plugin byte identity | the main compilation produces identical class files with and without the javac plugin |
| Main-jar identity (Gradle, Maven) | every class in the main jar equals the compiler output |
