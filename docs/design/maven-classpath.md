# Maven test classpath

Status: implemented as `OutputDirectorySwitch` (`org.apache.maven.execution.ExecutionListener`), installed by the
build extension `GlassBoxExtension`.

## Problem

Maven derives the test classpath from `project.build.outputDirectory`:

```
MavenProject.getTestClasspathElements() = target/test-classes, target/classes, <dependencies>
```

`maven-compiler-plugin:testCompile` receives it through a read-only parameter; Surefire and Failsafe build their
classpaths from the same project model. These goals, and only these, must see `target/glassbox-classes` instead
of `target/classes`. `jar`, `install`, `deploy`, the `test-jar` and other reactor modules must keep
`target/classes`. Constraints: never write into `target/classes` or `target/test-classes`; no leak into other
modules even if the build stops after `test-compile`; Maven 3.9 and 4.

## Options considered

| | Mechanism | Outcome |
|---|---|---|
| A | Surefire/Failsafe `classesDirectory` | test compilation not covered |
| B | Configure `classpathElements` of `testCompile` | read-only parameter |
| C | Opened directory as an extra dependency | `target/classes` stays first; javac takes the first class it finds |
| D | Swap `outputDirectory` in `process-classes`, restore in `prepare-package` | after `mvn test-compile` the reactor keeps the swapped value; downstream modules compile against opened classes |
| E | Swap the contents of `target/classes` | an interrupted build leaves opened classes there |
| F | Disable `default-testCompile`, compile tests in a GlassBox goal | works, but re-implements the compiler plugin |
| G | Swap `outputDirectory` per mojo execution from a build extension | chosen |

## Implementation

The plugin must be declared with `<extensions>true</extensions>`:

```xml
<plugin>
  <groupId>com.macstab.glassbox</groupId>
  <artifactId>glassbox-maven-plugin</artifactId>
  <version>${glassbox.version}</version> <!-- the GlassBox release, e.g. the one in the README -->
  <extensions>true</extensions>
  <executions>
    <execution>
      <goals><goal>policy</goal><goal>transform</goal><goal>verify</goal></goals>
    </execution>
  </executions>
</plugin>
```

`policy` and `fingerprint` are bound by the extension (`initialize`, `process-sources`) for a project that does not
bind them itself, so only `transform` and `verify` are required; `policy` is listed here because the javac plugin
reads the file it writes.

1. `GlassBoxExtension.afterProjectsRead` marks every project that declares the plugin (and does not set
   `glassbox.skip`), binds `policy` and `fingerprint` where the POM does not, injects the javac plugin into the compiler configuration unless `javacPlugin` is `false`,
   and wraps the session's `ExecutionListener` in `OutputDirectorySwitch`.
2. `glassbox:transform` (phase `process-classes`) fails if the extension did not mark the project. It writes
   `target/glassbox-classes` and the `@GlassBoxFor` copies below `target/glassbox/libraries`, and stores both
   paths in the project context (`ContextKeys.OPENED_CLASSES`, `ContextKeys.REPLACED_ENTRIES`; the keys carry the prefix
   `com.macstab.glassbox.maven.`, so they never collide with a user property such as `glassbox.openedClasses`).
3. `mojoStarted` fires before Maven configures the mojo, so `${project.build.outputDirectory}` and
   `${project.testClasspathElements}` resolve to the opened classes. For a goal in `SWITCHED_GOALS` the listener
   sets `outputDirectory` to the opened classes and the `File` of each replaced dependency artifact to its copy.
   For `testCompile` it also rewrites the javac plugin argument from `scope=main` to `scope=test` (`GB0212`).
   For Failsafe, which runs against the packaged jar unless `classesDirectory` is set, it sets that parameter of
   the execution to the opened classes, unless the POM sets it.
4. `mojoSucceeded`, `mojoFailed` and `mojoSkipped` restore all of it. The saved state lives in an
   `IdentityHashMap<MojoExecution, ...>` of the listener instance, not in static fields.
5. After Surefire and Failsafe (`mojoSucceeded`, `mojoFailed`), `CoverageTranslation` translates the JaCoCo
   execution data of the run to the original classes (see [semantics](../semantics.md#coverage)). JaCoCo's report
   goals are not switched: they read `target/classes` with the translated data. A file that cannot be translated
   is logged as a warning and recorded in the project; `glassbox:verify` reports it as a failure of that project
   (so `--fail-at-end` and the project's failure event work), which `failOnLeak` does not excuse. The test mojo
   itself stays as it was, so a test failure stays the reported one.

`SWITCHED_GOALS` is fixed; Kotlin or Groovy test compilers cannot be added:

```
org.apache.maven.plugins:maven-compiler-plugin:testCompile
org.apache.maven.plugins:maven-surefire-plugin:test
org.apache.maven.plugins:maven-failsafe-plugin:integration-test
```

Maven 4's concurrent builder (`-b concurrent`) starts the compilation and tests of dependent modules once a
module reached `ready`, so they run while its tests run. `ReactorReader` hands them the project artifact's file
first, which `compiler:compile` sets to `target/classes`; only without it does it fall back to
`project.build.outputDirectory`, the switched value. `glassbox:transform` therefore fails a concurrent build on more
than one thread when the project artifact has no file (`glassbox.allowConcurrentBuilder=true` accepts it with a
warning). The invoker tests `reactor-concurrent` and `concurrent-without-artifact-file` cover both.

The same builder does not pass through the phase `verify` for `install` and `deploy`, and runs `verify` before
`package` has produced a jar. `GlassBoxExtension.afterProjectsRead` therefore binds `glassbox:verify` to
`after:package` when, and only when, it runs on Maven 4 and the request's builder id is `concurrent`; see
[release safety](../release-safety.md). The invoker tests `concurrent-install-leak`, `concurrent-install-clean`,
`concurrent-explicit-verify-phase` and `maven4-default-builder-unchanged` cover it.

Failsafe under that builder runs at its default phases before the tests are compiled (4.0.0-rc-7), so the extension
refuses a Failsafe `integration-test` or `verify` execution that is not bound after the tests (`after:test`), when
the requested goals reach `integration-test`; `failOnLeak` does not apply. The invoker tests
`failsafe-concurrent-default` and `failsafe-concurrent-after-test` cover it.

A consequence, accepted as a known limit: the builder does not order Failsafe's `after:test` before `after:package`,
so `glassbox:verify` may run first. A JaCoCo translation failure of the Failsafe data (`CoverageTranslation`) is recorded in the project after `VerifyMojo`
ran (it sets `GlassBoxExtension.VERIFIED`), so nobody is left to fail the build with it. `CoverageTranslation`
then logs a warning that says so: the coverage of the integration tests is wrong, and the build stays green
because the leak check already ran, before the integration tests. Failing the build from the listener is not an
option (an exception there is an internal error that stops the whole reactor, see `OutputDirectorySwitch`).

Maven 4.0.0-rc-7's concurrent builder also does not reliably order a module's `clean` before its first
default-lifecycle step in a multi-module build with an aggregator parent. Any plugin that writes to `target` in
`initialize`, `glassbox:policy` included, can then fail with a missing file; this is the builder's ordering, not
GlassBox's.

`glassbox:verify` (phase `verify`) runs `LeakVerifier` over the main and every attached artifact; see
[release-safety.md](../release-safety.md).

## Verification

The invoker tests in `glassbox-maven-plugin/src/it` run on Maven 3.9 (wrapper) and Maven 4.0.0-rc-7
(`mavenIt3Jdk*`, `mavenIt4Jdk*`). `reactor` runs `test-compile` and then `verify` over two modules and asserts
that the downstream module sees the upstream member as `private`; `no-extension` asserts the failure without
`<extensions>true</extensions>`; `jacoco` compares `jacoco:report` with a build without GlassBox,
`jacoco-aggregate` covers `report`, `report-integration` and `report-aggregate` over Surefire, Failsafe and a
`@GlassBoxFor` copy, and `jacoco-unknown-format` the failure on execution data of an unknown format.
