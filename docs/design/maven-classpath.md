# GlassBox for Maven – Test Classpath Strategy

| | |
|---|---|
| Status | Decided and implemented: option G, as `OutputDirectorySwitch` (an `ExecutionListener`, not the `MojoExecutionListener` this document first proposed). |
| Date | 2026-11-29 |
| Decision needed | Which mechanism makes `testCompile`, Surefire and Failsafe see the opened classes |

## The problem

Maven derives every test classpath from `project.build.outputDirectory` (`target/classes`):

```
MavenProject.getTestClasspathElements() =
    target/test-classes, target/classes, <dependencies>
```

`maven-compiler-plugin:testCompile` takes this list through a **read-only** parameter, and Surefire and
Failsafe build their classpaths from it, too. GlassBox needs these three, and only these three, to see
`target/glassbox-classes` *instead of* `target/classes`. Everything else, above all `jar`, `install`,
`deploy`, other reactor modules and the `test-jar`, must keep seeing `target/classes`.

Hard constraints:

- never write into `target/classes` or `target/test-classes`,
- no leak to other reactor modules, even if the build stops after `test-compile`,
- Maven 3.9 and Maven 4, current compiler, Surefire, Failsafe and JaCoCo plugins.

## Options

| | Mechanism | Test compile | Test run | Leak risk | Verdict |
|---|---|---|---|---|---|
| A | Surefire/Failsafe `classesDirectory` | ✗ not covered | ✓ | none | incomplete |
| B | Configure `classpathElements` of `testCompile` | ✓ | – | none | the parameter is read-only: warning in Maven 3.9, error in Maven 4 |
| C | Add the opened directory as an extra dependency | ✗ `target/classes` stays first, javac takes the first class it finds | ✗ | none | does not work |
| D | Set `outputDirectory` to the opened classes in `process-classes`, restore it in `prepare-package` | ✓ | ✓ | **high**: after `mvn test-compile` the reactor keeps the swapped directory, downstream modules compile against opened classes | rejected |
| E | Swap the *contents* of `target/classes` and restore them later | ✓ | ✓ | **high**: an interrupted build leaves opened classes in `target/classes` | rejected; also violates "never write into `target/classes`" |
| F | Disable `default-testCompile`, compile the tests in a GlassBox goal | ✓ | ✓ with A | none | works, but re-implements the compiler plugin (options, processors, incremental compilation) |
| **G** | **`MojoExecutionListener` from the plugin as a build extension**: point `outputDirectory` to the opened classes *only for the duration of* `testCompile`, `surefire:test`, `failsafe:integration-test` and the JaCoCo report goals, and restore it immediately afterwards | ✓ | ✓ | **none**: the swap is limited to single mojo executions of the same module | **recommended** |

## Recommendation: G, with A as a second line of defense

```xml
<plugin>
  <groupId>com.macstab.glassbox</groupId>
  <artifactId>glassbox-maven-plugin</artifactId>
  <version>0.1.0</version>
  <extensions>true</extensions>
  <executions>
    <execution>
      <goals><goal>transform</goal><goal>verify</goal></goals>
    </execution>
  </executions>
</plugin>
```

How it works:

1. `glassbox:transform` (phase `process-classes`) writes `target/glassbox-classes`.
2. The plugin ships a `MojoExecutionListener` (Maven core API since 3.1, loaded because of
   `<extensions>true</extensions>`). Before a listed mojo of a project that ran `transform`, it sets
   `project.build.outputDirectory` to `target/glassbox-classes`; in `afterMojoSucceeded` and
   `afterExecutionFailure` it restores the original value. Nothing else in the build ever sees the swapped
   value.
3. Because the swap only lives inside one mojo execution of the same project, other reactor modules,
   `jar`, `install` and `deploy` always see `target/classes`, even if the build stops at any phase.
4. Surefire and Failsafe additionally get `classesDirectory` set to the opened classes when the extension
   is not active (for example if a user forgets `<extensions>true</extensions>`); `glassbox:verify` fails the
   build in that case with a clear message, because test compilation would then use the original classes.
5. `glassbox:verify` (phase `verify`) runs the same `LeakVerifier` as Gradle over the main jar, the
   `test-jar` and every attached artifact.

Which mojos are swapped is a fixed list (`maven-compiler-plugin:testCompile`,
`maven-surefire-plugin:test`, `maven-failsafe-plugin:integration-test`, `jacoco-maven-plugin:report`,
`jacoco-maven-plugin:report-integration`, `jacoco-maven-plugin:check`); users cannot extend it, for
example for Kotlin or Groovy test compilers.

## Risks to verify in checkpoint 4

| Risk | Check |
|---|---|
| Maven 4 changes the extension or listener API | invoker tests on Maven 4.0.0-rc-7 |
| Parallel builds (`-T`) | the listener swaps per project; invoker test with `-T 4` |
| The compiler plugin caches classpath elements before the listener runs | invoker test with incremental compilation |
| Maven daemon (`mvnd`) reuses listener instances | state is kept per project and per execution, never in static fields |

If Maven 4 rejects G, F is the fallback.
