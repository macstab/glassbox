# Release safety

Guarantees, each held by the mechanism below and checked by the tests at the end:

- No opened class, and no copy with wider access flags, in any archive the build produces; no class of the main jar
  grants more access than the compiler output (a class a packaging tool rewrote, for example relocating the packages
  it references, is fine as long as it widens nothing).
- Maven shows the opened classes only for the duration of single mojo executions of the same project.
- Modules of a multi-module build compile and test against each other's original classes, never the opened ones.
- The examples build byte-identical jars with and without GlassBox.

## Separate output

| | Gradle | Maven |
|---|---|---|
| Compiler output | `build/classes/java/main` | `target/classes` |
| Opened classes | `build/glassbox/classes/main` | `target/glassbox-classes` |
| Opened dependency copies (`@GlassBoxFor`) | `build/glassbox/libraries/<suite>` | `target/glassbox/libraries` |
| Policy, reports | `build/glassbox/policy.json`, `build/glassbox/reports/` | `target/glassbox/policy.json`, `target/glassbox/*.json` |

`glassboxClasses` (Gradle) and `glassbox:transform` (Maven, phase `process-classes`) copy the compiler output and
open the copy: access flags, `InnerClasses` entries, `module-info` exports and, for `unseal = true`, the
permitted subclasses change; method code and stack map frames stay byte for byte the same. A jar or class directory that declares a class named by `@GlassBoxFor` is copied as well; the
library directories keep the opened classes and their originals side by side (`opened/`, `original/`). Nothing is
written into the compiler output, `target/test-classes` or a dependency.

## Who sees the opened classes

Gradle (`SuiteWiring`): only the `JavaCompile`, `GroovyCompile` and `Test` tasks of the configured suites (`suites`, default
`["test"]`). On their classpath
the opened classes replace the main class directories and the main jar, and `@GlassBoxFor` copies replace the
original entries; main resources stay. Another artifact of the project itself on such a classpath (a Shadow jar
requested through the `shadowed` bundling attribute, a `runtimeElements` artifact replaced by `shadowJar`, a Spring
Boot jar variant) is recognised by its component, not by its file: it stays, with the opened classes right before it,
so they shadow the original classes in it. A jar that relocates the project's own packages cannot be opened this way:
its classes are not the ones the tests compile against. Entries without a component (`files(sourceSets.main.output)`,
a hand-built `Test` classpath) are still matched by file. `jar`, sources and javadoc jars, publications and every other consumer of
the main source set keep the compiler output. During an IDE import (`idea.sync.active=true`) the suites get the
plain classpath. If `glassboxClasses` is excluded from the task graph (`-x glassboxClasses`) or disabled, those
tasks would use missing or stale opened classes; a `doFirst` check (reading the task graph once, from
`taskGraph.whenReady`, into a `Provider` the configuration cache can serialize) fails them with a clear message
instead. The same holds for the library copies: if `glassboxLibraries<Suite>` of a suite is excluded
(`-x glassboxLibrariesTest`) or disabled, the suite's compile and test tasks fail while the task graph is made ready,
with a message naming that task, since their classpath is made of its replacements.

Maven (`OutputDirectorySwitch`, an `ExecutionListener` installed by `GlassBoxExtension`): on `mojoStarted` of
exactly these goals it sets `project.build.outputDirectory` to `target/glassbox-classes` and the files of
`@GlassBoxFor` dependencies to their copies, and restores both on `mojoSucceeded`, `mojoFailed` and `mojoSkipped`:

```
org.apache.maven.plugins:maven-compiler-plugin:testCompile
org.apache.maven.plugins:maven-surefire-plugin:test
org.apache.maven.plugins:maven-failsafe-plugin:integration-test
```

Failsafe runs against the packaged jar unless its `classesDirectory` is set, so it gets `classesDirectory` set to
`target/glassbox-classes` for that execution instead, unless the POM sets it; the project artifact is never touched.

Other goals, other reactor modules, `jar`, `install` and `deploy` see `target/classes`, also when the build stops
in the middle. State is keyed by `MojoExecution`, so `-T` builds do not share it. Maven 4's concurrent builder
(`-b concurrent`) builds other modules while this one runs its tests; they resolve it through the project
artifact's file, which `compile` sets to `target/classes`. Without that file Maven would fall back to the switched
output directory, so `glassbox:transform` then fails the build (a `pom` packaging module and a module whose
output directory holds no class, such as a test-only module, have nothing to read and are not affected); `glassbox.allowConcurrentBuilder=true` accepts
the risk with a warning on every build. Details: [design/maven-classpath.md](design/maven-classpath.md).

`glassbox:transform` runs at `process-classes`, in the same `mvn` process as the three goals above that fail
outright without the opened classes (`testCompile`, `test`, `integration-test`); a lifecycle build always reaches
it first. Running one of them alone, in its own process, skips transform and would otherwise fail with a
misleading `IllegalAccessError`; `OutputDirectorySwitch` fails that goal with a clear message instead, unless
the goal itself is skipped (`maven.test.skip`, `skipTests`, ...), the project never activated GlassBox, or
`glassbox:transform` itself ran but skipped (its own `skip`, possibly only on that execution or behind an
expression): the tests then simply run unopened, exactly as without GlassBox. The missing `transform` is the one
failure `OutputDirectorySwitch` raises from the execution listener, deliberately: it is a configuration error that
has to stop before any test runs, and Maven treats an exception from a listener as an internal error, so it stops
the whole reactor whatever `--fail-at-end` or `--fail-never` say. JaCoCo's report and check goals are
not guarded the same way: they commonly run on their own, long after the tests, to regenerate a report from
already-recorded execution data; without the opened classes they only report a coverage mismatch for the affected
classes, not a crash.

JaCoCo execution data of Surefire and Failsafe that cannot be translated to the original classes (an unknown
format, a damaged file) is not thrown from the listener, for the same reason. It is logged as a warning at that
point (the coverage of that project is wrong) and recorded in the project; `glassbox:verify` of that project then
fails with the full message, so `--fail-at-end` lets independent modules finish and the project's failure event
fires. A build that runs no `glassbox:verify` for it (`mvn test`) keeps the warning and does not fail.

## Verification

`verifyGlassBoxNoLeak` (Gradle) and `glassbox:verify` (Maven, phase `verify`) both call `LeakVerifier`. Both are
also required to actually run, not only to pass:

- Gradle, per archive: every `AbstractArchiveTask` (`jar`, `war`, `bootJar`, `shadowJar`, `distZip`, a custom `Zip`
  or `Tar`, ...) checks exactly the file it just wrote, right after writing it
  (`VerificationWiring.ArchiveSelfCheck`). An archive is never produced without being checked, and checking one
  never needs another archive to be built first. The self-check compares only against this project's own classes
  (the compiler output and `glassboxClasses`), not the per-suite `@GlassBoxFor` library directories. That avoids a
  cycle with a same-project test suite that depends on this project's own jar (`implementation(project())`). An
  archive found `UP_TO_DATE` or restored `FROM_CACHE` is not re-checked: its content did not change since the build
  that wrote it. The opened and original classes are deliberately not inputs of archive tasks, so changing them
  alone never forces every archive to be rebuilt.
- Gradle, aggregate: `verifyGlassBoxNoLeak` checks every archive against the per-suite library directories too, at
  `check` and publish time. It never depends on an archive task, because that would make `check` build every
  archive of the project and cycle for one that depends on `build`. It runs after whichever archive tasks are
  already in the graph (`mustRunAfter`) and checks the output file of each one that exists on disk, built in this
  build or left over from an earlier one. A task that is no longer registered is not considered, so the output of a
  removed task is never mistaken for one still worth publishing. The rules for left-over archives follow below.
- Gradle, excluded archives: an archive whose own `dependsOn` closure reaches `verifyGlassBoxNoLeak` (for example a
  `Zip` that depends on `build`, which depends on `check`) is left out of that ordering and of the task's inputs,
  because either would be a real cycle. Only its self-check covers it, for as long as the build script keeps the
  dependency. The limit is the aggregate task's wider checks (a `@GlassBoxFor` library's opened classes, `GB0212`),
  not `GB0601`, which the self-check still proves.
- Gradle, archive order: every archive task runs after `glassboxClasses` when both are in the graph, so its
  self-check reads this build's opened classes. An archive that `glassboxClasses` itself needs, such as a jar of
  the same project that the main code compiles against (`implementation(files(stubsJar))`), is not ordered, because
  that would be a cycle; its self-check may read the opened classes of an earlier build, which still finds every
  exact or marked copy.
- Gradle, publishing: `verifyGlassBoxNoLeak` is a dependency of `check` and of every publishing task. A task is a
  publishing task if it is a `PublishToMavenRepository`, `PublishToMavenLocal` (`AbstractPublishToMaven`) or
  `PublishToIvyRepository`, or if its group is `publishing` (case-insensitive) and its name does not start with
  `generate` (`generatePomFileFor*Publication` and `generateMetadataFileFor*` write a descriptor and publish
  nothing), or if its name is exactly `publishPlugins` (`com.gradle.plugin-publish`) or `artifactoryPublish`
  (Artifactory), which set no such group. A name starting with `publish` is not enough: `publishDocs` publishes no
  archive and stays free of the check. Another publisher is covered if it sets the `publishing` group. The dependencies are read
  lazily when the task graph resolves them, so a task registered later, even in a later `afterEvaluate`, is covered.
- Gradle, guard: a `whenReady` check fails the build if something is published while `verifyGlassBoxNoLeak` was
  excluded (`-x`) or disabled (`enabled = false`). With `failOnLeak = false` it lets the build go on; the archives it
  publishes log `GB0602` when they are built or found up to date (not in a `--dry-run`, which runs no task). Archives
  need no such guard, since their self-check runs whether or not `verifyGlassBoxNoLeak` is in the graph. An `onlyIf`
  on the task is not caught: its predicate can depend on state that is only correct once other tasks have run, so
  checking it before any task of the graph has executed could answer wrongly either way (see `VerificationWiring`).
  For archives this is not a gap, because their self-check is not mediated by that `onlyIf`.

  Isolated Projects (`-Dorg.gradle.unsafe.isolated-projects=true`, tested on every Gradle version of the matrix, 8.13 and later) is supported: under it a
  project may neither read the task dependencies of a task nor the tasks of the task graph that other projects
  created, so `VerificationWiring` asks the project's own tasks (the publishing ones, whether the graph holds them)
  instead of `graph.getAllTasks()`, and reads `BuildFeatures` to see that the feature is active. What is lost
  under it: the exclusion of an archive that depends on `verifyGlassBoxNoLeak` (above) needs to walk task
  dependencies, so it is off, and every archive is ordered before `verifyGlassBoxNoLeak`; an archive that the build
  script makes depend on `build` then closes a dependency cycle, which Gradle reports and names. Break it (an
  archive that `build` needs must not depend on `build`) or run without Isolated Projects. For the same reason
  every archive is ordered after `glassboxClasses` (archive order, above), so a jar the main code compiles against
  closes a cycle too. Everything else, the
  self-check of every archive, the aggregate task and the publishing guard, behaves as without it. Without the
  feature the behaviour is unchanged.

  Archives of an earlier build, left on disk, are checked less than the ones this build wrote. An archive that
  no task of this build produced was written from other classes than the current compiler output: a class in it
  that has been narrowed since looks exactly like a widened one, so the full check would report a leak that is
  not one, and a left-over jar may hold anything, so it must not fail a build that never made it. The aggregate
  task therefore checks such an archive only for an exact copy of an opened class (`GB0601`), and `GB0212` (the
  test API and engine in the main code) only for the archives built in this build; the main jar always counts
  as built. The task logs both lists at `info` level: `GlassBox: archives built in this build, checked in
  full: ...` and `GlassBox: archives left over from earlier builds, checked for exact opened copies only: ...`
  (run with `--info`). The report (`exactCopyOnly`) names the left-over ones. If a later build builds one of
  them, `verifyGlassBoxNoLeak` runs again in that build, even where it would otherwise be `UP-TO-DATE`, since the
  earlier verdict was only the exact-copy one, and checks the archive in full.
- Maven: `GlassBoxExtension.afterProjectsRead` fails the build for a project that uses GlassBox and is not
  skipped if the requested goals name a default-lifecycle phase at or after `package`, where an archive could
  first be produced, and no `verify` execution of the plugin is bound to a real phase, or every bound one is set
  to phase `none` or skipped, with `skip` resolved for that execution as Maven resolves it for its goal (the
  execution's `<skip>`, the plugin's, then `-Dglassbox.skip` and the properties; a project whose every execution
  is skipped is left alone before this check); by the time this hook runs, Maven has already interpolated
  `<phase>` and `<skip>`, command line first, then the project's own properties, so `<skip>${skipLeaks}</skip>`
  counts too. The check looks at the binding,
  not at the phase it runs in: `mvn package` and `mvn integration-test` pass it although the build stops before
  the phase `glassbox:verify` runs in (`verify` by default), and an execution bound to an earlier phase counts as
  bound. A goal that names no such phase
  (`mvn clean`, `validate`, ...) is never affected. Again unless `failOnLeak = false`, which warns
  instead; the extension reads it the way Maven hands it to the `verify` goal: `<failOnLeak>` of the `verify`
  execution (or, if there is none, of the plugin), and only where the POM leaves it unset
  `-Dglassbox.failOnLeak` (command line, then system properties) and the project property. A value in the POM
  is not overridden by `-D`, as for any Maven parameter. With several `verify` executions, every one of them must
  have `failOnLeak = false` for the build to go on with a warning. A project with `glassbox.skip = true` on every execution logs a warning that its leak check is off too.
- Maven 4 with the concurrent builder (`-b concurrent`, on the command line or in `.mvn/maven.config`; Maven 4 rc-7
  takes the builder id from `-b` only, not from a property): that builder runs `install` and `deploy` without
  passing through the phase `verify`, and runs the
  phase `verify` itself before any archive exists, so `glassbox:verify` in its default phase would either not run
  at all (the archive is installed unchecked) or check nothing (`verified 0 archive(s)`). Only in that case, the
  extension binds every `verify` execution without a `<phase>` to `after:package` (a `verify` goal that shares its
  execution with `policy` or `transform` moves to an execution of its own; the others keep their phases) and logs
  `GlassBox: Maven 4 concurrent builder: leak check bound to after:package`. An execution with a phase of its own
  other than `none` or `after:package` fails the build at project read when the requested goals could build an
  archive, because the concurrent builder would not run it after the jar; remove the phase, use `after:package`, or
  build without `-b concurrent` (`failOnLeak = false`, read per execution as above, warns instead). Maven 3 and Maven 4's other builders
  are unchanged. The Maven version is read from `RuntimeInformation` (major version 4 or later, any qualifier).

  Failsafe under the concurrent builder: in 4.0.0-rc-7 that builder runs Failsafe's default phases
  (`integration-test`, `verify`) right after `validate`, before the tests are compiled, so the integration tests
  would find no test, or none of the opened classes. When the requested goals reach `integration-test` or later,
  the extension therefore fails the build at project read if a Failsafe `integration-test` or `verify` execution
  has no phase of its own or one the builder runs too early; `failOnLeak` does not soften this, it is a
  correctness issue. Bind both goals after the tests:

  ```xml
  <execution>
    <id>integration</id>
    <phase>after:test</phase>
    <goals><goal>integration-test</goal><goal>verify</goal></goals>
  </execution>
  ```

  (`after:unit-test` and `none` are accepted too; `after:test` is the one verified to run after Surefire with the
  opened classes, invoker test `failsafe-concurrent-after-test`; `failsafe-concurrent-default` covers the refusal.
  `after:package` is refused, invoker test `failsafe-concurrent-after-package`: the builder runs Failsafe after
  the jar there, but the tests were never compiled, so it finds none.) Note that the concurrent builder's `install` compiles no tests and its `verify` builds no
  jar. Maven 3 and Maven 4's other builders are unchanged.

  Known limit: the builder does not order `after:test` before `after:package`, where the leak check runs. If the
  JaCoCo execution data of the integration tests cannot be translated to the original classes
  ([semantics](semantics.md#coverage)) after `glassbox:verify` ran, that is only a warning (*... The build does not
  fail on it because glassbox:verify already ran ...*) and the coverage of the integration tests is wrong while the
  build stays green. Unit tests and every other builder still fail the build, as long as `glassbox:verify` runs after
  `integration-test` (its default phase `verify` does). A project that binds it earlier, for example to `package`,
  on another builder gets the same limit, with a warning that does not name the concurrent builder (*... because
  glassbox:verify ran before the integration tests ... bind glassbox:verify after integration-test ...*).

Once running, both call `LeakVerifier`. Originals are the compiler output plus the `original/` library classes;
opened classes are those in the opened trees whose bytes differ from the original. For every `.class` entry of
every checked archive, also inside a `.jar`, `.war`, `.ear` or `.zip` entry nested in it up to 8 levels deep (for
example `app.jar!/BOOT-INF/lib/lib.jar!/com/acme/Foo.class`; an archive nested deeper is not searched and is reported
as not checked, `GB0603`, a warning):

1. A class that carries the `GlassBoxOpened` marker, wherever it is found: leak. The transformer writes this
   invisible annotation into every class it opens (the main output and library copies alike). It is matched by
   simple name, so a relocated marker still matches, and the type does not exist at runtime. The finding names
   the class and, when the original is in the same archive tree, the original too (`... is an opened copy of
   com/acme/Svc.class ...`). A relocating shade plugin, a coverage agent or any other tool that changes the copy
   beyond recognition does not hide it. The marker is also found when only exact copies are checked.
2. Bytes equal to an opened class, wherever in the archive they are found: leak.
3. For a class without the marker (a tool such as ProGuard or R8 can drop invisible annotations): simple name and
   member shape (field and method names and descriptors, with package names stripped) of an opened class, and
   access flags wider than that class's compiler output (`AccessSummary.widens`). Because the shape ignores
   package names, this also catches a relocated copy whose formerly private member is still widened. A class is
   only taken for a relocated copy when the original is not in the same archive, or in an archive around it, at its
   own path: a Spring Boot or WAR dependency in `BOOT-INF/lib` or `WEB-INF/lib` with the shape of a project class in
   `BOOT-INF/classes` is not reported. Members are matched by their full key first; only members a relocation
   rewrote are compared without package names, and only when both sides have the same number of them, so a class
   that lost one of two overloads differing only in a package is not mistaken for a widened one.
   Rules 3 and 4 do not apply to the classes opened with `@GlassBoxFor`: see [library classes in an
   archive](#library-classes-in-an-archive).
4. In the main jar, a class that exists in the compiler output, or a relocated copy of one, must not grant more access
   than it: a wider visibility of the class, a member or an `InnerClasses` entry, a dropped `final`, or a dropped
   `PermittedSubclasses` (`AccessSummary.widens` and `widensRelocated`). A class whose bytes differ for any other
   reason is fine: `maven-shade-plugin` (which by default replaces the main artifact with the shaded jar) and Gradle
   Shadow rewrite the project's own classes to reference the relocated packages, and both are supported. A finding
   is reported under its own header ("the main artifact grants more access than the compiler output"), not as a
   leak of opened classes, because nothing GlassBox opened leaked. `module-info.class` is exempt, because packaging
   adds attributes such as `ModulePackages`.

The marker is the exact check; rule 3 is a fallback by shape. A tool that removes invisible class annotations and
also renames or restructures the class (ProGuard or R8 with obfuscation or repackaging of the project's own classes)
leaves only the fallback, which can miss a copy whose shape changed too. Keep such a tool out of the path between
the opened classes and the artifact, or run it on the original classes.

Entries below `BOOT-INF/classes/` and `WEB-INF/classes/` are compared by their path after stripping that prefix,
so Spring Boot jars and wars are covered by all four rules. Spring Boot fat jars need nothing extra: `glassbox-javac` and `glassbox-rules` carry
`Spring-Boot-Jar-Type: annotation-processor` in their manifest, so the Spring Boot repackager leaves them out of
`BOOT-INF/lib`. A `META-INF/versions/<N>/` entry is compared with the
compiler output at its own path when the compiler wrote one (multi-release projects); otherwise rules 1 to 3
compare it with the base class, while rule 4 does not apply. Only files that start with a zip header (`PK\3\4` or
`PK\5\6`) are read as archives: a `Zip` (`distZip`, a custom one) is read like any other archive, but a `Tar`
(`distTar`), a plain (`ustar`) tar with no zip header, cannot be, and is reported as not checked (`GB0603`, a
warning) instead of being skipped silently or treated as a leak; the same is true of any other archive or
compressed file (gzip, bzip2, xz, zstd, 7z, rpm, deb). On Gradle, an archive task's own check leaves out that
warning for its output when nothing GlassBox wrote is among the task's inputs, neither a file under
`build/glassbox` nor a loose `.class` file that is an exact copy of an opened class (a `Sync` or `Copy` to a
staging directory that the archive packs): a distribution then holds only jars that their own archive tasks have
verified, scripts and third-party jars, so a `Tar` such as `distTar` stays quiet. A `Tar` that packs the opened
classes, directly or by way of a staging directory, is still reported by its own task when it is built.
`verifyGlassBoxNoLeak` leaves out the warning only for an archive of this build whose task inputs hold nothing
GlassBox wrote, by the same test, whether that task ran, is `UP-TO-DATE` or came `FROM-CACHE`, and for every
left-over archive (one whose task is not part of this build); any other archive of this build that cannot be read keeps
it. The limit: a left-over `Tar` that packs opened classes, directly or by way of a staging directory, stays quiet until
its task runs again, which checks it by its own self-check. `verifyGlassBoxNoLeak` runs again on the next build while its
last report holds a `GB0603`, so the warning shows on every build, like the other warnings. Files that cannot hold classes, such as the Maven 4
consumer POM, signatures or SBOMs, are skipped.

| | Archives checked | Main jar |
|---|---|---|
| Gradle | every `AbstractArchiveTask` of the project, by its own self-check (`jar`, `war`, `bootJar`, `shadowJar`, `distZip`, a custom `Zip` or `Tar`); `verifyGlassBoxNoLeak` checks the same set again (a tar it cannot read stays `GB0603` unless its own task decided it was noise), except an archive that depends on it, plus `TestApiVerifier`, at `check`/publish time | the enabled `jar` task; a Jar task that replaces a disabled `jar` at the same path (`tasks.jar { enabled = false }` with a `shadowJar` without classifier) is a regular archive, checked by rules 1 to 3 |
| Maven | main artifact, attached artifacts (`test-jar`, attached assemblies), `additionalArtifacts` | main artifact |

A configured `additionalArtifacts` entry that is not an existing file (a misspelled name, or an assembly built after `verify`) fails the build with the path named, so the check never passes without having looked at the archive; with `failOnLeak = false` it is a warning.

The same task and goal run `TestApiVerifier`, which reports GlassBox's test API or engine on the main runtime
classpath or in the archives (`GB0212`; warnings with `allowGlassBoxInMain`). Gradle writes the findings to `build/glassbox/reports/leaks.json`.

A leak is `GB0601` (error) and fails the build:

```
[GB0601] shop-1.0.0-leaky.jar!/com/acme/shop/PriceCalculator.class: the artifact contains the
  GlassBox-opened version of com/acme/shop/PriceCalculator.class; opened classes must only be used by tests
```

`failOnLeak = false` (Gradle `glassbox { }`, Maven `glassbox.failOnLeak`) turns errors into warnings and logs
`GB0602`: on Gradle once per project in every build that builds an archive, also one found `UP-TO-DATE` or taken
`FROM-CACHE`, or runs `verifyGlassBoxNoLeak`, which is then never up to date; on Maven once per project in every build that runs GlassBox, also one that never reaches `glassbox:verify`. `severities` cannot
lower `GB0601`: `PolicySettings` rejects `none`, `info` and `warn` for it, so the switch above stays the only one.

### Library classes in an archive

The classes opened with `@GlassBoxFor` belong to a library, not to the project: the main runtime classpath can
resolve another version of that library than the tests use, and that version's untouched class may have wider access
than the test version. For such a class (an `original/` and `opened/` pair that `LibraryTransformer` wrote, found at
the same class name in the archive), GlassBox therefore applies only these checks, in this order:

| The class in the archive | Recognised by | Result |
|---|---|---|
| has the `GlassBoxOpened` marker | the marker | `GB0601`, error |
| is exactly the opened bytes | the SHA-256 of the bytes | `GB0601`, error |
| has lost the marker, same structure as the test classpath original, only access wider | the structure | `GB0601`, error |
| has another structure and wider access than the test version | the structure differs | `GB0604`, warning (configurable) |
| has another structure and no wider access | | nothing |

The structure comparison reads both class files with ASM and rewrites them to one canonical form: the visibility and
`final` bits of the class, its `InnerClasses` entries, fields and methods are cleared, `PermittedSubclasses` and the
marker are dropped (these are all that opening changes), and the debug information (source file, line numbers, local
variable tables, parameter names) and the stack map frames are not read, so a tool that merely strips the marker and
the debug attributes does not hide an opened copy. Everything else must be equal: every member with its descriptor,
signature, annotations and constants, the supertypes, the nest, and every instruction of every method. The
comparison runs only for a library class that differs from the test version in bytes and has wider access, so
unchanged libraries cost nothing.

The limits, stated plainly. A different library version that differs from the test version in access only (same
members, same code, same annotations) cannot be told from an opened copy that lost its marker, and is reported as
`GB0601`; a version that differs in anything else is `GB0604`. And `GB0604` is a warning because it is ambiguous: it
is most likely the library at another version, but it is also what an opened copy looks like after a tool rewrote
it.

**Obfuscators, optimisers, shrinkers and shading.** ProGuard, R8 and similar tools, and shading steps that strip
annotations or rewrite class bytes (renaming, repackaging, merging, inlining, changing code), can turn an opened
copy into a class that no check recognises: no marker, other bytes, another structure. The leak check then misses it,
and shows at most the `GB0604` warning. The same holds for the project's own classes, where only the shape fallback
(rule 3) remains. Run the leak check on the archive **before** such a step, and check the post-processed archive
separately: on Maven list it in `additionalArtifacts` of the `glassbox:verify` execution; on Gradle add it to the
`artifacts` of the `verifyGlassBoxNoLeak` task (a `GlassBoxVerifyNoLeakTask`) and make the task depend on the task
that produces it, because the task builds none of them itself. A post-processed archive can still hide a copy from
that second check, so keep the opened classes out of everything that feeds the post-processing step: the check
before it is the one that holds.

## Not covered

- A tool that builds a container image straight from the compiler output, with no archive in between (Gradle's or
  Maven's Jib plugin, for example): the leak check only inspects archives (every `AbstractArchiveTask`, the main
  and attached artifacts), and Jib reads `build/classes/java/main` / `target/classes` directly, never producing
  one. GlassBox never writes into that directory, so the opened classes could only reach such an image through a
  deliberate misconfiguration, for example pointing Jib at `build/glassbox/classes/main` instead.
- Test runners other than Surefire, Failsafe and the `Test` tasks of the configured Gradle suites (PIT mutation
  testing, for example): they run against the original classes, so a test that uses an opened member fails with
  `IllegalAccessError`. Run the tests under Surefire, Failsafe or a configured suite; there is no switch that
  shows the opened classes to another runner.
- Invoking a packaging or deploy goal directly on Maven, without the lifecycle (`mvn jar:jar`, `mvn
  deploy:deploy`, ...): the check that a `verify` execution runs (`GlassBoxExtension.afterProjectsRead`) looks at
  the requested goals naming a lifecycle phase at or after `package`, so only a lifecycle build (`mvn package`,
  `install`, `deploy`, also via `<defaultGoal>`) triggers it; a goal invoked on its own reaches no phase and is
  not checked.
- Maven 4 phases the extension does not name: it knows `all`, `build`, `unit-test`, `prepare-package` (which
  packages on Maven 4) and the `before:`, `after:` and `at:` forms of any phase it knows (checked against Maven
  4.0.0-rc-7). A phase a later Maven 4 release adds, or a custom lifecycle's phase, is not recognised, so a build
  that requests only that reaches no check even if it packages; `ready`, `sources`, `resources`, `test-sources`
  and `test-resources` build no archive and need none.
- On Gradle, an archive whose own `dependsOn` closure reaches `verifyGlassBoxNoLeak` (a `Zip` the build script
  makes depend, transitively, on `build`): never checked by the aggregate task, only by its own self-check, so a
  `@GlassBoxFor` library's opened classes packed into it and `GB0212` on the main runtime classpath are not
  caught for that archive specifically, only `GB0601` is. Removing the dependency on `build`, so the archive no
  longer reaches `verifyGlassBoxNoLeak`, lets the aggregate task cover it like any other.

## Tests of the guarantees

The golden release tests build every example with and without GlassBox and require byte-identical main, sources
and javadoc jars: `GoldenReleaseTest` (Gradle TestKit; `gradle-basic`, `gradle-multimodule`, `gradle-jpms`,
`gradle-glassboxfor`) and `MavenGoldenTest` (`build-logic`, task `mavenExamples`, part of `check`;
`maven-basic`, `maven-jpms`, without GlassBox via `-Dglassbox.skip=true`). `GlassBoxPluginTest` compares class
files with and without the javac plugin per `--release`. Module isolation: `CheckoutTest` in
`gradle-multimodule` and the Maven invoker test `reactor` (`test-compile`, then `verify`) assert that the
upstream member is still `private`. Invoker tests `basic` and `leak` cover the main-jar widening rule and `GB0601`, `shade-relocation` a main jar rewritten by a relocating shade,
`no-extension` the missing extension, `transform-not-run` a switched goal run alone, `transform-not-bound` and `transform-phase-none` a `transform` goal
that no phase runs (the build fails naming the binding, once the requested goals name `test-compile` or later, instead of the
single-goal message), `skip-transform-execution`
that a transform execution skipped on its own leaves `OutputDirectorySwitch` silent, not the "did not run"
message; `verify-not-bound`, `skip-verify-execution` and `verify-phase-none` that a `verify` goal which would not
run fails the build, that `failOnLeak = false` still accepts it, that a goal before `package` is never affected,
and that a `${...}`-expressed `skip` or `phase` is resolved rather than taken literally; `skip-false-on-execution` that an execution's `<skip>false</skip>` keeps the project active despite
`-Dglassbox.skip=true`; `skip-in-pom` the warning
for a globally skipped project; `LeakVerifierTest` the rules above. On Gradle, `GlassBoxPluginFunctionalTest`
covers the same ground: `glassboxClasses` excluded or disabled, a project dependency does not build the other
project's publication artifacts or its `verifyGlassBoxNoLeak`, a custom `Zip` packing the opened classes fails
the build at that `Zip` task, excluding or disabling `verifyGlassBoxNoLeak` or giving it a no-op `onlyIf` no
longer lets a leaking archive escape (it still fails, at the archive task, with or without the aggregate task
in the graph), `failOnLeak = false` turns that into a warning instead, the configuration cache stays reusable
and an unchanged archive is not re-checked, and a task grouped `publishing` without the `publish` name prefix,
even one registered in a later `afterEvaluate`, still runs the check first. A `Zip` that itself depends on
`build` does not cycle through the aggregate verification and can still be built directly, its own self-check
still running, and `check` does not build the `application` plugin's `distZip`/`distTar` just to check them. `GlassBoxForFunctionalTest` covers the `@GlassBoxFor` library case the
same way: a `Zip` packing an opened library copy left over from an earlier, unrelated build (its task never part
of this one's graph) still fails `check`, and publishing such a `Zip` still fails, caught before any publish task
of that publication runs.

## Threat model

### Build plugins

Sources, annotations and build configuration are trusted; they already control the build. The boundary is
between test-only and published output, held by the separate directories, the per-task or per-mojo classpath
switch, and `GB0601` over the packaged bytes.

The policy file (`build/glassbox/policy.json`, `target/glassbox/policy.json`) is build output of
`glassboxPolicy` or `glassbox:policy`, derived from that configuration and trusted by the javac plugin, the IDE
agents and the IDE plugins.

### IDE agents

The editor compilers of Eclipse, VS Code and NetBeans have no extension point for access decisions; two Java
agents weave them at class load:

- `ide/jdt` (`GlassBoxAgent`; ECJ in Eclipse and the VS Code language server): `VisibilityWeaver` wraps
  `canBeSeenBy(...)` and `SourceTypeBinding.isNestmateOf`; `ProblemWeaver` drops sealed-supertype problems for
  `unseal = true`.
- `ide/javac-agent` (`JavacAgent`; nb-javac in NetBeans): `ResolveWeaver` wraps `Resolve.isAccessible`;
  `LogWeaver` wraps `Log.report(JCDiagnostic)` for the same sealed-type errors;
  `LowerWeaver` wraps `Lower.needsProtectedAccess`, so javac does not fail on an opened protected member when it
  writes class files (it answers `false` only where no enclosing class could hold the accessor).

The hooks (`JdtHook`, `JavacHook`) act only when the compiler denied an access, only for files under the
policy's test source roots (`TestSources.isTest`), and keep the compiler's answer on any failure. Transport
(`ide/agent-core`): the woven static initializer calls `HookLoader`, which loads the hook class through the
system class loader by reflection and stores its `MethodHandle[]` in the synthetic field `glassbox$hooks`; on
failure the field stays `null` and the compiler runs unmodified. The system property
(`com.macstab.glassbox.jdt.hooks`, `com.macstab.glassbox.javac.hooks`) is only a marker, with the version of the agent jar as its value (`"true"` before 2.0), for the IDE
plugins, which offer to update an agent older than their own.

The agents run with the IDE's permissions. After consent (Eclipse dialog, NetBeans notification, VS Code prompt
with "Add", "Not Now" and a persisted "Don't Ask Again"), the plugins copy the agent to `~/.glassbox/agents/`
(atomic move) and add `-javaagent` to `eclipse.ini`, `java.jdt.ls.vmargs` in the VS Code user settings (never the
workspace's) or `netbeans_default_options` in `netbeans.conf`. IntelliJ uses `JavaErrorFilter` and needs no agent.

### In scope

- An opened class, or a copy with widened access flags, in a published artifact despite `verifyGlassBoxNoLeak`
  or `glassbox:verify`.
- Making the check pass or skip on a leaking build other than through `failOnLeak = false`, or that switch
  without `GB0602`.
- Agent weaving that changes an access decision for main code, or for test code the policy does not allow.
- Code execution or path traversal from a crafted `policy.json`, annotation value or other project input.
- The startup file edit: following a planted symlink, a non-atomic write, or adding the agent without consent.
- Tampered release assets: a mismatch with the signature or `SHA256SUMS` (see [RELEASE.md](../RELEASE.md)), or a
  compromised build or publishing pipeline.

### Not in scope

- Access the project configured with `@GlassBox`, `@GlassBoxFor` or the policy.
- A test outside the `@GlassBoxFor` set failing to compile (`GB0201`): that is the control working.
- An IDE, build tool or machine the attacker already controls; writing `-javaagent` into a startup file the
  attacker can already write adds nothing.
- Third-party code (JDK, ECJ, nb-javac, Gradle, Maven, the IDEs, the Red Hat Java extension): report upstream.
