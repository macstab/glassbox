# Configuration

Gradle and Maven build the same `Policy` (`glassbox-rules`); an invalid regex, rule id or severity fails the
build before anything runs. Patterns are Java regexes with full match (`(?i)` for case-insensitive) and accept
the [placeholders](semantics.md#test-access); `{module}` is the Gradle project name or the Maven `artifactId`.

## Requirements

The Gradle plugin needs Gradle 8.13 or newer and builds the tests with a JDK 17 or newer toolchain; the Maven
plugin needs Maven 3.9 or newer.

The tests are Java tests. Groovy tests work in Gradle with limits, Kotlin and Scala tests are not supported
(see [Limitations](../README.md#limitations)); the Gradle plugin warns once per project that applies the `scala` or
`scala-base` plugin, when the build is configured: a build that reuses the configuration cache prints no warning.

## Options

| Gradle `glassbox { }` | Maven `<configuration>` | Default | Effect |
|---|---|---|---|
| `suites` | | `["test"]` | source sets whose test tasks see the opened classes; a test task named like a source set belongs to that source set, and any other one to the suite whose class directories it runs, so a task such as `testJdk17` or an extra `jvm-test-suite` target is included; a suite whose classpath has no main output (it does not use the main code) gets no opened classes, only the library copies; `main` fails the build with a `GlassBox: suites ...` message; a name that is not a source set of the project is ignored with one warning per project, so a multi-project build can set `listOf("test", "integrationTest")` for every subproject |
| `targets { deny(...) }` | `<denyTargets><denyTarget>` | empty | types never opened, by source name `com.acme.Outer.Inner` (`GB0106`) |
| `members { deny(...) }` | `<denyMemberNames><denyMemberName>` | empty | members never opened, by name (`GB0107`) |
| `members { denyTypes(...) }` | `<denyMemberTypes><denyMemberType>` | empty | fields never opened, by Java type such as `char\[\]` (`GB0107`) |
| `access { testPackage(...) }`, list `testPackages` | `<testPackages><testPackage>` | empty | allowed test packages |
| `access { testClass(...) }`, list `testClasses` | `<testClasses><testClass>` | empty | simple names of allowed test classes |
| `access { denyTestPackage(...) }`, list `denyTestPackages` | `<denyTestPackages><denyTestPackage>` | empty | denied test packages; deny wins |
| `access { denyTestClass(...) }`, list `denyTestClasses` | `<denyTestClasses><denyTestClass>` | empty | denied test class names |
| `severity("GB0301", "warn")` | `<severities><GB0301>warn</GB0301>` | per [rule](rules.md) | `none`, `info`, `warn`, `error`; `GB0601` only `error`. `severity("GB0112", "warn")` turns a missing reason into a warning, `severity("GB0113", "warn")` a missing required attribute such as `until` |
| `frameworkPackages` | `<frameworkPackages><frameworkPackage>` | 14 prefixes ([frameworks](semantics.md#frameworks)) | annotation prefixes for `GB0302`; setting replaces the defaults (Maven: empty means defaults) |
| `allowAccept` | `<allowAccept>` | `true` | `false` makes every `accept` a `GB0104` and ignores it |
| `closeExpired` | `<closeExpired>` | `false` | `true`: an expired `until` stops opening instead of only reporting `GB0502` |
| `requiredAttributes` | `<requiredAttributes><requiredAttribute>` | empty | attributes beyond the reason that every `@GlassBox` must carry: `until` (a version); missing is `GB0113`. The reason (`value`, `reason` on `@GlassBoxFor`) is always required and needs no entry; `value` is accepted here for older configurations and changes nothing. The IDE fixes insert the missing ones as empty placeholders |
| `requiredAudit` | `<requiredAudit><requiredAuditItem>` | empty | audit data every `@GlassBox` element must carry in its own `@GlassBoxAudit`: `risk` (a level above `UNRATED`), `ticket` (non-blank); missing is `GB0108`. Checked by the javac plugin and by the IDE declaration checks, which read the annotation from the source, since it is not in the class files |
| `javacPlugin` | `<javacPlugin>`, `glassbox.javacPlugin` | `true` | `false` removes the javac plugin: no compile-time checks, no [test access](semantics.md#test-access) rules |
| `failOnLeak` | `<failOnLeak>` (plugin or `verify` execution), `glassbox.failOnLeak` (`verify`) | `true` | `false` reports leaks as warnings and logs `GB0602`: on Gradle once per project in every build that builds an archive (also `UP-TO-DATE`) or runs `verifyGlassBoxNoLeak`, on Maven once per project in every build that runs GlassBox, also `mvn package` without `glassbox:verify`; the only way to turn off the leak check, since on Gradle every archive checks itself regardless of whether `verifyGlassBoxNoLeak` runs. Also the only way to go on when the check itself would not run: a missing, skipped or unbound `glassbox:verify` (Maven), or `verifyGlassBoxNoLeak` excluded or disabled while something is published (Gradle) |
| `allowGlassBoxInMain`, `-Pglassbox.allowGlassBoxInMain` | `<allowGlassBoxInMain>`, `glassbox.allowGlassBoxInMain` | `false` | `true` downgrades `GB0212` to warnings, logged like `GB0602` for `failOnLeak = false`, and writes it as a warning to `policy.json`, so the IDEs agree; also env `GLASSBOX_ALLOW_GLASSBOX_IN_MAIN=true` (precedence below). A `severity("GB0212", "none")` stays `none`; a `GB0212` set to `info` is raised to `warn` |
| | `<allowConcurrentBuilder>`, `glassbox.allowConcurrentBuilder` (`transform`) | `false` | `true` lets a Maven 4 concurrent build (`-b concurrent`) go on when the project artifact has no file, so other modules could see the opened classes; logged as a warning on every build ([release safety](release-safety.md)) |
| | | | Maven 4 with `-b concurrent`: `verify` executions without a `<phase>` run at `after:package`, not `verify` ([release safety](release-safety.md)) |
| | `<skip>`, `glassbox.skip` | `false` | skips all goals and the extension for the project |
| | `<openedClasses>`, `glassbox.openedClasses` | `${project.build.directory}/glassbox-classes` | directory of the opened main classes |
| | `<additionalArtifacts><additionalArtifact>` (`verify`) | empty | further archives to check, such as an unattached assembly; files that cannot hold classes (POMs, signatures, SBOMs) are skipped, other archives GlassBox cannot read, such as a tar, are reported as not checked ([`GB0603`](rules.md#gb0603)); an entry that is not an existing file fails the build, with `failOnLeak = false` it only warns |

The Maven extension reads `skip`, `javacPlugin` and `allowGlassBoxInMain` before any goal runs. It resolves `skip` for
every execution the way Maven resolves it for that execution's goals (the execution's `<skip>`, then the plugin's, then
`-D`, then a project property) and leaves the project alone only if every execution resolves it to `true`; one execution
with `skip = false` keeps GlassBox on for the project. `javacPlugin` and `allowGlassBoxInMain` apply to the compiler of
the whole project, so the extension reads them from the plugin-level `<configuration>`, then `-D`, then a project
property; `<execution>` values of these two are not seen.

`allowGlassBoxInMain` is resolved the same way on Gradle and Maven: a value set in the build file wins (Gradle: the
`glassbox { }` block, then `-Pglassbox.allowGlassBoxInMain`; Maven: the execution, then the plugin `<configuration>`, then
`-Dglassbox.allowGlassBoxInMain`, the system and the project properties), so an explicit `false` is not overridden. The
environment variable `GLASSBOX_ALLOW_GLASSBOX_IN_MAIN` applies only when nothing else sets it; the default is `false`.

On Gradle, the property `glassbox.allowGlassBoxInMain` is a Gradle property: it is read from the `gradle.properties` of
the root project, from `-P`, from the `gradle.properties` of `GRADLE_USER_HOME`, and from the environment (as
`ORG_GRADLE_PROJECT_glassbox.allowGlassBoxInMain`, or `GLASSBOX_ALLOW_GLASSBOX_IN_MAIN` as above) only. The
`gradle.properties` file of a subproject is not read: set it in the root project, or in the `glassbox { }` block of the
subproject.

```kotlin
glassbox {
    suites = listOf("test", "integrationTest")
    targets { deny(".*\\.api\\..*") }
    members { deny("(?i).*(password|secret|token|privateKey).*"); denyTypes("char\\[\\]", "javax\\.crypto\\..*") }
    access { testClass("{outer}Test"); denyTestPackage(".*\\.legacy") }
    requiredAttributes = listOf("until")
    requiredAudit = listOf("risk", "ticket")
    severity("GB0301", "warn")
}
```

```xml
<plugin>
  <groupId>com.macstab.glassbox</groupId>
  <artifactId>glassbox-maven-plugin</artifactId>
  <version>X.Y.Z</version>
  <extensions>true</extensions>
  <configuration>
    <denyTargets><denyTarget>.*\.api\..*</denyTarget></denyTargets>
    <testClasses><testClass>{outer}Test</testClass></testClasses>
    <requiredAttributes><requiredAttribute>until</requiredAttribute></requiredAttributes>
    <requiredAudit><requiredAuditItem>risk</requiredAuditItem><requiredAuditItem>ticket</requiredAuditItem></requiredAudit>
    <severities><GB0301>warn</GB0301></severities>
  </configuration>
  <executions>
    <execution><goals><goal>policy</goal><goal>fingerprint</goal><goal>transform</goal><goal>verify</goal></goals></execution>
  </executions>
</plugin>
```

## Gradle tasks

| Task | Runs | Output below `build/glassbox/` |
|---|---|---|
| `glassboxPolicy` | before compilation | `policy.json`, `project.version` |
| `glassboxFingerprint` | before `compileJava` | `fingerprint/main.snapshot` |
| `glassboxClasses` | after `compileJava` | `classes/main`, `reports/main.json`, `access/opened-main.json` |
| `glassboxScan<Suite>` | before `compile<Suite>Java` | `@GlassBoxFor` declarations, `declarations/<suite>.json` |
| `glassboxLibraries<Suite>` | before `compile<Suite>Java` | opened copies in `libraries/<suite>`, `reports/<suite>-libraries.json` |
| `verifyGlassBoxNoLeak` | `check`, before every `publish*` | `reports/leaks.json` |

Every `AbstractArchiveTask` also checks the archive it just wrote on its own, right after writing it, whether or
not `verifyGlassBoxNoLeak` runs in that build.

Only the compile and test tasks of the configured suites are rewired. With the `jacoco` plugin, the last action
of each of those test tasks translates its execution data (`destinationFile`) to the original classes; every
JaCoCo report reads the main classes ([semantics](semantics.md#coverage)).

## Maven goals

| Goal | Default phase | Output |
|---|---|---|
| `glassbox:policy` | `initialize` | `target/glassbox/policy.json`, `target/glassbox/project.version` |
| `glassbox:fingerprint` | `process-sources` | hands its fingerprint to `glassbox:transform` in memory, nothing on disk |
| `glassbox:transform` | `process-classes` | `target/glassbox-classes`, `target/glassbox/report.json`; `@GlassBoxFor` copies in `target/glassbox/libraries`, `libraries.json` |
| `glassbox:verify` | `verify` | checks the main artifact and every attached archive |

A plugin bound to `process-classes` after `glassbox:transform`, such as `jandex-maven-plugin` or a JPA enhancer, changes
`target/classes` after the copy was taken. When test compilation starts, the extension compares the content of
`target/classes` with what `glassbox:transform` read; if it changed, the copy is taken and opened again, so the tests
see the classes as the main artifact holds them, whatever order the POM declares the plugins in.

`glassbox:transform` asks Maven for the compile classpath only, so `mvn process-classes` also works in a reactor where a module has a test-scoped dependency on a sibling's `test-jar` (that sibling's test classes exist only after its `test-compile`). The test classpath is resolved inside the goal, and only when a test source declares `@GlassBoxFor`; such a build needs the test-scope dependencies to be resolvable at `process-classes`.

The extension (`<extensions>true</extensions>`) adds `policy` (at `initialize`, the compiler reads its file) and
`fingerprint` (at `process-sources`) to the model of every project that does not bind them already, so a POM that
forgot to list a goal still compiles and still gets the before-compile snapshot [ide.md](ide.md#test-runs-started-by-the-ide)
describes, not only the after-compile fallback. It switches
`project.build.outputDirectory` to the opened classes and replaced dependency files to their copies only for the
duration of `maven-compiler-plugin:testCompile`, `maven-surefire-plugin:test` and
`maven-failsafe-plugin:integration-test`. For both test goals it also sets the `classesDirectory` of that execution to the opened classes, so Failsafe does not
run against the packaged jar; a `classesDirectory` left unset or blank, left as an unresolved `${...}` expression, or
equal to the original output directory is replaced, while any other directory the POM names is kept. After Surefire and Failsafe it translates the JaCoCo execution data of
the run to the original classes ([semantics](semantics.md#coverage)). It adds `glassbox-javac` to every
`maven-compiler-plugin` execution: to `annotationProcessorPaths` when configured, otherwise as a `provided`
dependency of the project's build model. The project's own `pom.xml`, which `install` and `deploy` publish, does not
name it.

`maven-compiler-plugin` 4.x (Maven 4 only) resolves the test classpath itself, through Maven 4's dependency resolver, so
it cannot be shown the `@GlassBoxFor` copies. A project with such copies that compiles its tests with 4.x fails at
`testCompile` with a GlassBox message that asks for `maven-compiler-plugin` 3.x (3.16.0 is tested; it also runs on
Maven 4). A project without `@GlassBoxFor` declarations is not affected: 4.x compiles against the opened classes of the
project itself.

That injected `provided` dependency is part of the dependency list every plugin of the build reads, which has these
known limits; none of them changes what consumers get at runtime, since a `provided` dependency is not transitive:

- `maven-dependency-plugin`'s `analyze-only` reports it as an unused declared dependency, since no class of the project
  uses it, and a build with `failOnWarning=true` fails. Add `com.macstab.glassbox:glassbox-javac` to
  `ignoredUnusedDeclaredDependencies` of the analyze configuration.
- `maven-shade-plugin` writes its dependency-reduced POM (`createDependencyReducedPom`, on by default) from that list
  and installs and deploys it as the project's POM: the published POM of a shaded artifact names `glassbox-javac`
  with scope `provided`.
- An SBOM built from the project's dependencies lists `glassbox-javac` and its dependency `glassbox-rules` as
  components, for example CycloneDX with `includeProvidedScope` (its default `true`).

Configuring `annotationProcessorPaths` on the compiler plugin avoids all three: GlassBox then adds `glassbox-javac`
to the processor paths and injects no dependency.

The javac plugin runs only where `maven-compiler-plugin` compiles with javac, its default `compilerId`. Another
compiler, such as `<compilerId>eclipse</compilerId>` (ECJ), ignores `-Xplugin:GlassBox`: the rules only the javac
plugin checks (marked J in [rules](rules.md)) are off, among them test access (`GB0201`, `GB0202`), `GB0212` at compile
time and `GB0108`. The extension resolves `compilerId` for every compiler execution (the execution, the plugin, then
`maven.compiler.compilerId`) and logs a warning on every build that uses another compiler. The opened classes and the
leak check, `GB0212` in the archives included, work as with javac.

Every setting follows Maven's own precedence for a mojo parameter, in the extension as in the goals: a value the POM
sets wins, and `-Dglassbox.<name>` (command line, then `MAVEN_OPTS`, then the project's properties) applies only to a
parameter the POM leaves unset (for `javacPlugin` and `allowGlassBoxInMain` the extension reads the plugin level only, see
above). `<skip>false</skip>` in the POM, on the plugin or on one execution, therefore keeps GlassBox on despite
`-Dglassbox.skip=true`. A POM value that is still an unresolved `${...}` expression stands for the parameter's default,
as in Maven, so `<skip>${undefined}</skip>` counts as `false`. Should a goal still run with `skip = false` in a
project the extension left alone, `glassbox:transform` and `glassbox:verify` fail and name the conflicting `skip`
settings.

The `glassbox:policy` and `glassbox:fingerprint` executions the extension adds for a POM that does not bind them take
the plugin-level `<configuration>` and the policy settings of the POM's own executions (`requiredAudit`, `severities`,
`testClasses`, ...), and run with `skip = false`: the project is active, so `-Dglassbox.skip=true` does not turn off the
policy the compiler reads. All goals share one policy file, and the extension picks the settings of the policy it adds
like this: an execution whose policy settings equal the plugin level is not compared with anything, and the policy
takes the settings of the one execution that deviates from the plugin level (so a `transform` at plugin level and a
`verify` that sets `denyTargets` is no conflict, and the policy file gets the `denyTargets` of `verify`). The build
fails, and names both executions, only if two executions each deviate from the plugin level in different ways; the
order of nested entries, for example of the `severities`, does not matter. Set the policy settings once at plugin
level, or alike in every execution.

Maven 4's concurrent builder (`-b concurrent`, 4.0.0-rc-7) does not reliably order a module's `clean` before its
first default-lifecycle step in a multi-module build with an aggregator parent. A plugin that writes to `target`
in `initialize`, `glassbox:policy` included, can then fail with a missing file. Run `clean` separately
(`mvn clean`, then `mvn -b concurrent verify`) or build without `-b concurrent`.

The same builder can also hand the compiler an empty dependency set when another goal of the same module, such as
`resources:testResources`, starts at the same moment ([apache/maven#13590](https://github.com/apache/maven/issues/13590),
[#14081](https://github.com/apache/maven/issues/14081), both fixed after 4.0.0-rc-7). The build then fails now and then with `plug-in not found: GlassBox` (or a missing package
without GlassBox); running it again passes. Maven 3 and Maven 4's default builder are not affected. The leak check under that
builder and the one limit it brings for integration-test coverage are described in
[release safety](release-safety.md).

## Policy file

Both plugins write the policy as JSON (`"format": 1`) with `testSourceRoots` (Gradle: source directories of the
configured suites, all languages; Maven: `getTestCompileSourceRoots()`), the single rule GlassBox uses to tell
test code from main code. Maven writes the policy at `initialize`; when test compilation starts, the extension writes
the test roots again if a plugin added one since, such as `build-helper-maven-plugin`'s `add-test-source`
(`src/it/java`), and the records of the opened classes and library copies follow, so they do not turn stale. The javac plugin gets `-Xplugin:GlassBox policy=<file URI>`, `scope=main|test` and,
for test compilation, one `access=<file URI>` per file of opened elements.

### The project version

The project version is not part of `policy.json`: the policy is an input of every compilation and archive
task, and a release bump must not invalidate their caches. It is written to its own file next to the policy,
`project.version` (`build/glassbox/project.version`, `target/glassbox/project.version`), which holds the
version and a newline.

- The javac plugin gets it as `version=<percent-encoded version>` (only `%XX` escapes are decoded, a `+`
  stays a plus, so `1.0.0+build.1` is a valid version) only when `requiredAttributes` lists
  `until`; then a version change recompiles (Gradle: the argument is an `@Input` of the compile task, empty
  otherwise) and `until` is checked against it during compilation (`GB0502`). Without `until` in
  `requiredAttributes` the compiler does not know the version, so an `until` that is used anyway is checked by
  `glassboxClasses` / `glassbox:transform` only, which take the version as an input of their own.
- The IDEs read `project.version` for the `until` suggestions and the `until` check. A `policy.json` written
  by GlassBox 1.x still carries a `projectVersion`; it is used when no `project.version` is beside it (or
  that file is empty), so a project built with 1.x keeps working until its next build. `"format"` stays `1`:
  the field is optional and nothing else changed.
