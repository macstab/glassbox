# IDEs

An IDE checks access on the source, not on the opened classes the build produces: without GlassBox support every
use of an opened member in a test is an error (*"applyDiscount(BigDecimal) has private access in
PriceCalculator"*), although the build compiles and runs the test.

Only the build plugins produce the opened classes. Tests run through Gradle or Maven always use them; tests the
IDE runs with its own runner use them as far as the IDE allows, see [Test runs started by the IDE](#test-runs-started-by-the-ide).

## Mechanism

The access decision belongs to the compiler the editor runs.

- IntelliJ IDEA has an extension point for it: `GlassBoxErrorFilter` implements
  `com.intellij.java.codeserver.highlighting.JavaErrorFilter` (`com.intellij.lang.java.javaErrorFilter`) and drops
  the `ACCESS_*`, inaccessible-type and `CLASS_EXTENDS_SEALED_*` errors the rules allow. A member that is accessible
  by itself but selected from an opened type (`client.session().close()`, `client.session()::close`) is decided as a
  `reference` to that type, like the javac plugin does; an import is decided for the classes of its file. Fixes come through
  `JavaErrorFixProvider`; completion, gutter icons and inspections through the regular plugin APIs. No agent.
- Eclipse and VS Code (jdt.ls of *Language Support for Java by Red Hat*) compile with ECJ, NetBeans with nb-javac.
  Neither has such an extension point, and hiding a marker afterwards leaves completion and navigation broken. A
  Java agent wraps the compiler's own checks as its classes load: `ide/jdt` (`glassbox-jdt`) wraps `canBeSeenBy`
  of the ECJ bindings, `SourceTypeBinding.isNestmateOf` and `ProblemReporter.sealedSupertypeDoesNotPermit`;
  `ide/javac-agent` (`glassbox-javac-agent`) wraps `Resolve.isAccessible`, `Log.report(JCDiagnostic)` and
  `Lower.needsProtectedAccess`, which keeps javac from failing on an opened protected member when it writes class
  files. Both share `HookLoader` from `ide/agent-core`. The fixes, reflection rewrite, completion, declaration checks and use
  counts come from one engine on the JDT DOM, `ide/jdt-fixes`, used by `ide/eclipse`, by the jdt.ls bundle
  `ide/jdtls` and by `ide/netbeans`.

A wrapped check only turns a rejected access into an allowed one and returns the compiler's own result on any
failure. The woven classes are internal, so integration tests pin each supported compiler: ECJ 3.47 in a headless
Eclipse and in jdt.ls 1.63.0, javac on JDK 17, 21, 25 and 27, nb-javac `jdk-27+26` and NetBeans 32.

Test code is decided as in the build: a file below a test source root in `build/glassbox/policy.json` or
`target/glassbox/policy.json` (written on every build); a custom Gradle build directory or Maven
`project.build.directory` is found too, below any other direct subdirectory of the project, the newest if more than
one exists. A `policy.json` written by another GlassBox version is read leniently: rule ids, `requiredAttributes` and
`requiredAudit` items this version does not know are ignored with one warning in the log, the rest applies. (The settings in the
POM or build script stay strict; a typo there fails the build.) Before the first build the agents use `src/<set>/(java|kotlin|groovy|scala)/` with `<set>` other than
`main`; IntelliJ and the fix engine use the IDE's own test roots (`test="true"` in `.classpath`). Main code keeps
every access error.

## Features

| | IntelliJ IDEA | Eclipse | VS Code | NetBeans |
|---|---|---|---|---|
| Access errors removed in tests | error filter | agent | agent in jdt.ls | agent |
| Tests extend a type opened with `unseal = true` | yes | named classes only | named classes only | yes |
| Fix: `@GlassBox` for all tests | Alt+Enter | Ctrl+1 | Ctrl+. | Alt+Enter |
| Fix: `@GlassBox` only for this test class | yes | yes | yes | yes |
| Fix: `@GlassBoxFor` for a library member | yes | yes | yes | yes |
| Fix: *Add missing GlassBox attributes* (GB0110, GB0112, GB0113) | Alt+Enter, template | Ctrl+1 assist, linked mode | Ctrl+., snippet | Alt+Enter, caret in first placeholder |
| Fix: *Add inherited = true* for a pattern that matches only inherited members (GB0207) | Alt+Enter | no, the problem names the fix | no, the problem names the fix | no, the problem names the fix |
| Optional *Add @GlassBoxAudit* on an opened element | intention, risk choices | Ctrl+1 assist, linked mode | refactoring, snippet | hint, caret in the ticket |
| Completion of `accept`, `risk` and `until` in GlassBox annotations | contributor | content assist | completion | completion |
| Reflection to plain Java | intention, inspection | quick assist | *Refactor...* | hint |
| Find reflection usages in test code | *Tools* menu | *Search* menu | Command Palette | *Source* menu |
| Completion of opened members | yes | yes | yes | yes |
| Completion of members not opened yet, opened when chosen | yes | no | yes | yes |
| Opened members marked | gutter icon, click lists tests | code mining `N uses in tests` (click: those uses in the Search view), info marker | CodeLens `N uses in tests` | glyph, `N uses in tests` as tooltip |
| Declaration checks with rule ids (GB0101 to GB0212, including GB0108 when the policy lists `requiredAudit`) | inspections | problem markers | diagnostics | hints |

The features apply only in a project that uses GlassBox: `glassbox-annotation` (`@GlassBox`) or `glassbox-api`
(`@GlassBoxFor`, the setup for libraries) is on its classpath, whatever the jar is named, or the project builds the
annotation itself. Everywhere else the plugins stay out: no fixes, no reflection markers, no completion, no changes to
test runs, and the test classpath is left as the IDE computed it.

The fixes read *Open 'Calc.state' for tests with @GlassBox*, *Open 'Calc.state' only for CalcTest with @GlassBox*
(adds `testClasses`) and *Open 'Client.reset()' for this test class with @GlassBoxFor*. An existing `@GlassBoxFor` is extended. JDK types
get no fix: in IntelliJ the classes of the `java.*` and `jdk.*` modules, as in the build, so a library in a `javax`
package can be opened; Eclipse, NetBeans and VS Code still go by the `java.*`, `javax.*` and `jdk.*` packages.

IntelliJ counts a member that `@GlassBox` opens as accessible only for the tests of its own module, of its production
module and, for a custom suite without one (such as `integrationTest`), of the main source set of the same Gradle
project, because the build tests every other module against its original classes. A test of another module keeps the
access error, completion offers the member as not opened, and the fix is `@GlassBoxFor` in the test.

IntelliJ skips some checks of a call whose target it finds inaccessible. For a call or creation whose access error
GlassBox removes (also a method selected from a class that `@GlassBox` opens), the plugin runs them itself, with IntelliJ's messages: the arguments must fit the parameters, and a
checked exception of an opened method must be caught or declared, as javac requires.

Eclipse, VS Code and NetBeans apply the same rule: a member that `@GlassBox` opens is accessible for the tests of the
module that declares it, in any of its source sets, and for no other test. Their compilers know no IDE modules, so a
module is a project directory: the nearest directory above a file that holds a Gradle or Maven build file
(`build.gradle(.kts)`, `settings.gradle(.kts)`, `pom.xml`) or a source set (`src/<set>/java`, `kotlin`, `groovy` or
`scala`). A class belongs to the module if its source file, class file or jar lies in that directory and not in a project
below it, or if one of the module's source sets holds its source file. A test of another module keeps the access error,
and the fix is `@GlassBoxFor` in the test.

A new declaration always starts with an empty reason to fill, never an invented one: `@GlassBox("")` (`reason = ""`
on `@GlassBoxFor`), with the caret between the quotes (IntelliJ template, Eclipse linked mode, VS Code snippet,
NetBeans caret). The build rejects a blank reason, and so does the editor: the rules' GB0112 shows as an error on a
blank or missing reason in every IDE. An IDE plugin 2.x on a project still built with GlassBox 1.x shows these
mandatory-reason errors, which the old build does not produce; update the build to match. `until = ""` is added (rule GB0113 shows it as an error) where the project's
[`requiredAttributes`](configuration.md) list `until`. A fix that annotates another file (an element of the main code opened from a test) leaves the caret in the test
in Eclipse, VS Code and NetBeans, which cannot place a caret into a file they have not opened; IntelliJ follows into
the file.

`accept` is empty by default. Only a framework annotation on the element or its class adds
`accept = GlassBox.FRAMEWORK` automatically (`Conflict.FRAMEWORK` on `@GlassBoxFor`), the one conflict the IDEs tell
for certain. `OVERRIDE` is never added on its own: an overriding subclass, a `final` method (GB0305 cannot be accepted
at all) and the other conflicts are left to the build and to the author's deliberate choice.
*Add missing GlassBox attributes* completes an existing declaration: missing attributes go to the end, the caret
into the first placeholder.

### Completion inside GlassBox annotations

| | IntelliJ IDEA | Eclipse | VS Code | NetBeans |
|---|---|---|---|---|
| `accept = ` offers `GlassBox.OVERRIDE` / `FRAMEWORK` (`Conflict.*` on `@GlassBoxFor`), also as a whole `accept = ...` attribute | yes | yes | yes | yes |
| `risk = ` of `@GlassBoxAudit` offers the risk constants | yes | yes | yes | yes |
| `until = "` offers the project version's release (for a pre-release), the next minor and the next major | yes | yes | yes | yes, with Ctrl+Space |

NetBeans closes the quote you type, so after `until = "` press Ctrl+Space if the list does not open by itself; its own
automatic popup after `=` and `"` appears only inside the arguments of a GlassBox annotation.

`until` takes the project version from the `project.version` file the build writes next to `policy.json` (a
`policy.json` of GlassBox 1.x with a `projectVersion` is the fallback), so the IDE needs one build
first. For `1.2.0-SNAPSHOT` it offers `1.2.0`, `1.3.0` and `2.0.0`; for a release such as `1.2.3` only `1.3.0` and
`2.0.0`, because the build closes an opening once the project version reaches `until`, so the release itself would
be expired at once. A pre-release such as `1.2.3.4-SNAPSHOT` offers its release `1.2.3.4`, build metadata
(`1.2.0+build-5`) is ignored, and a project version that is no semantic version is read leniently (`1.2.0.Final` counts as the release `1.2.0`, `1.2.0.RC1` as a pre-release of it); one that does not start with a number (`unspecified`) gets no suggestions.

### The optional audit

`@GlassBoxAudit` is never added automatically. On an element that `@GlassBox` opens, the header offers *Add
@GlassBoxAudit* (IntelliJ intention, Eclipse Ctrl+1, VS Code refactoring, NetBeans hint). It inserts
`@GlassBoxAudit(risk = GlassBoxAudit.LOW, ticket = "")`, the risk the build's GB0108 suggests (`UNRATED` does not
satisfy a policy that requires audit data), with the ticket to fill. IntelliJ also offers the other risks as the
choices of its template; the other IDEs change the risk with the completion above. Where the policy requires audit
data and the element has none (GB0108, reported at the `@GlassBox`), IntelliJ and NetBeans attach the same fix to the
problem; Eclipse and VS Code offer it at the problem as well, since the annotation is in the header. An audit that
exists but lacks the risk or the ticket is completed by hand.

The rewrite handles Spring `ReflectionTestUtils` (`setField`, `getField`, `invokeMethod`), commons-lang3
`FieldUtils`, `MethodUtils`, `ConstructorUtils`, Mockito's and PowerMock's `Whitebox`, and `getDeclaredField` /
`getDeclaredMethod` / `getDeclaredConstructor` with `setAccessible(true)` and `Class.forName`. It opens each target
in the same edit, drops needless casts, unwraps `try`/`catch` of reflective exceptions and removes unused imports:

```java
int state = (int) ReflectionTestUtils.getField(calc, "state");  // before
int state = calc.state;                                          // after; Calc gets @GlassBox("") private int state;
```

*GlassBox: Find Reflection Usages* lists every place in test code the rewrite handles, each with the rewrite:

- IntelliJ IDEA (*Tools*, *Find Action*): runs the inspection over the project; the results view rewrites one place
  or, with *Fix all*, every place.
- Eclipse (*Search*, *Quick Access*): problem markers in the workspace's test code, shown in the *Problems* view;
  *Quick Fix* (Ctrl+1) rewrites. Markers stay until the next search or their quick fix; they also vanish on restart (they are not persistent).
- VS Code (*GlassBox: Find reflection usages* in the Command Palette): diagnostics in the *Problems* view with the
  rewrite as quick fix; a changed file is checked again.
- NetBeans (*Source*): the places in the open projects in the *Output* window; a click opens one, where the hint
  offers the rewrite.

## Test runs started by the IDE

A test run through Gradle or Maven (`./gradlew test`, `mvn test`, or the IDE's Gradle or Maven run configuration)
always gets the opened classes. A run of the IDE's own test runner uses the IDE's compiler output, where nothing is
opened; a test that uses an opened member fails there with `IllegalAccessError`. Where the IDE lets a plugin change
that run's classpath, GlassBox puts the opened classes of the **last** Gradle or Maven build in front of the IDE's
output and the `@GlassBoxFor` library copies in place of their originals:

| IDE run | Result |
|---|---|
| IntelliJ IDEA: JUnit and TestNG run configurations and gutter runs, with *Build and run using: Gradle* or *Delegate IDE build/run actions to Maven* | opened classes in front |
| IntelliJ IDEA: *Build and run using: IntelliJ IDEA* (JPS) | the build already fails, see below |
| VS Code: *Test Runner for Java* (Testing view, CodeLens *Run Test*) | opened classes in front |
| Eclipse: *Run As > JUnit Test* | `IllegalAccessError`, explained in a GlassBox dialog |
| NetBeans | tests of Gradle and Maven projects always run through Gradle or Maven |

Before such a run GlassBox checks the copy of the run's project (`build/glassbox/classes/main` for Gradle,
`target/glassbox-classes` for Maven, or the location a custom build directory's marker names, see below). The run
never starts against a stale copy, but it also never stays blocked: on a missing or stale copy it starts on the
IDE's own classpath, unpatched, and a warning explains why a test that uses an opened member will fail instead
(IntelliJ: a balloon in the GlassBox notification group; VS Code: a warning message):

- **missing**: *GlassBox: the opened classes of `<project>` are missing. Build them once with Gradle
  (`./gradlew glassboxClasses`) or run the tests through Gradle.* (Maven: `mvn process-classes`).
- **stale**: not decided by file timestamps, but by an exact fingerprint. `glassboxClasses` and `transform` record,
  in the marker next to `policy.json`, the main source roots the build compiled (no resources, no generated roots
  below `build/` or `target/`) and a fingerprint over every file below them (its path, size and a SHA-256 of its
  content) plus the policy content and the project version (`project.version`, which with `closeExpired` decides
  what is opened) that decided what to open. An IDE recomputes that fingerprint over exactly those
  roots and compares; any difference is stale, named where that is possible: *GlassBox: the opened classes of
  `<project>` are older than your code (`src/main/java/...` changed since the last build). Rebuild them with Gradle
  (`./gradlew glassboxClasses --rerun`) or run the tests through Gradle.* (Maven: `mvn process-classes`). A changed
  policy (`glassbox {}` or the Maven plugin's configuration) or project version is reported the same way, without
  naming a file (*the GlassBox configuration or the project version changed since the last build*). A
  marker from before this fingerprint existed, or from a GlassBox version that fingerprinted by file timestamp
  instead of content, is always stale, with a message to rebuild once.

  `glassboxClasses` takes the main source roots, the policy and the project version as inputs (their content, not their timestamps), so
  Gradle reruns it, and refreshes the fingerprint, on any real edit, even one that leaves the compiled bytecode
  unchanged, for example a comment. Touching a file without changing it (same content, a newer modification time)
  is not stale: the hash is unchanged, whether the newer time comes from an editor's save or from a build cache hit
  that restores another build's timestamps along with its content.

  The fingerprint is taken *before* compilation reads the sources, not after: `glassboxFingerprint` (Gradle) and
  `glassbox:fingerprint` (Maven, bound to `process-sources`, the latest default phase before `compile`) snapshot
  the main sources first, and `compileJava` / `compile` run only after that. Gradle orders `compileKotlin` the same
  way if the Kotlin plugin is applied (Groovy's and Scala's own compile task already runs after `compileJava`, so
  neither needs a rule of its own). A save landing between the snapshot and compilation still shows up as stale,
  because the marker keeps recording the code from before the save, never the save itself: the only consequence is
  one extra, safe stale warning the next build clears, never a build that looks fresh on code it never actually
  compiled. The build extension adds `glassbox:fingerprint` at `process-sources` itself, so a POM that never lists
  the goal still gets it; only a build that reaches `glassbox:transform` without going through the lifecycle at all
  (for example `mvn glassbox:transform` alone) or that binds and disables `fingerprint` itself falls back to the
  old limit: the fingerprint is then taken at `transform` time, after compilation, so a save in that narrower
  window is not detected until the next build. The same fallback applies, over every current root, to a main source
  root a plugin adds *after* `glassbox:fingerprint` already ran (for example `build-helper-maven-plugin` bound to
  `compile`, or to `process-sources` but declared after GlassBox): `glassbox:transform` notices the root is
  missing from the snapshot, fingerprints every root itself at the after-compile limit, and logs which root was late.

  A tool that rewrites main sources in place *after* the snapshot (for example a formatter bound to
  `process-sources` but declared after GlassBox) is indistinguishable from an edit made the same way: the IDE's
  fingerprint, taken over the rewritten bytes, disagrees with the marker's, taken before the rewrite, so the next
  check reports stale once, the safe direction, never fresh on code the build never actually compiled. It stays
  stale on every following check only if the tool keeps writing different bytes on every build, for example a
  timestamp it embeds; a formatter that converges to the same bytes once the sources are already formatted goes
  back to fresh on the build after that.

With a build delegated to Gradle or Maven (IntelliJ), the IDE's build before the run already rewrites the copy. In
VS Code and Eclipse the IDE compiles itself, so run the Gradle or Maven command after changing main code. The run's
project is the Gradle or Maven project of the run configuration's module (IntelliJ) or of the launch's project
(VS Code); a run without a module is left alone. The library copies are matched by path: Gradle lists original and copy in
`build/glassbox/libraries/test.replaced`; Maven keeps only the copies, under the original's file name, and a copy
belongs to the original recorded in `libraries/test.fingerprint` (below) with that file name, if exactly one has it.
An entry that is the original of a copy is replaced, even beside another jar of the same name. For Gradle and Maven
alike, an entry is also replaced by file name if exactly one classpath entry and exactly one copy have that name (the
IDE may resolve the same library at another path than the build did). A Maven copy that no classpath entry receives
(two opened originals share a file name, or the original is not on the run's classpath) is not dropped silently: the
run keeps the original and warns *GlassBox: the library copies of `<project>` could not all be matched to the
classpath of this run, ...*, naming the copy. Only the `test` suite's copies are used.
VS Code also patches the module path of a modular test launch the same way (opened classes in front, library copies in place of
their originals) if it holds a test output folder. In the other IDEs the module path stays as the IDE computed it: neither is replaced there.

The library copies have a check of their own, independent of the opened main classes: they depend on the test sources
(any test file can gain a `@GlassBoxFor`), on the library artifacts they were copied from and on the policy, and the
fingerprint above covers none of them. The library step (`glassboxLibrariesTest` for Gradle, the `transform` goal for
Maven) records, in `libraries/test.fingerprint` next to the copies, the Java files below the scanned test source
roots (path, size, SHA-256, no generated roots), every original library entry the copies were made from (path, size,
SHA-256; a class directory by a digest over its files), the test files that declare `@GlassBoxFor` (`declares=`
lines, `library-format=2`) and the policy digest, in the marker's format. Before the run swaps a copy in, the IDE
recomputes that and compares. Only a change that can alter the copies counts: a recorded declaring file that
changed or is gone, a changed or new test file that now declares `@GlassBoxFor`, an original that changed or is
gone, none of the recorded originals on the run's classpath any more (a dependency version changed), or a changed
policy. Editing, adding or removing any other test file never warns: a project that declares no `@GlassBoxFor` and
has no copies is never warned about. The new-declaration check reads the changed or new file and looks for the
annotation (`@GlassBoxFor` or `@com.macstab.glassbox.api.GlassBoxFor`) outside comments and literals; that is a
text search, not a parse, which is safe because a false positive (another annotation of that name) only adds a
warning and keeps the originals, it never swaps a stale copy in. In those cases the
original libraries stay on the classpath, the opened main classes stay in front,
and the warning names the reason: *GlassBox: the library copies of `<project>` are older than your test code or
dependencies (`src/test/java/...` changed since the last build), so they are not used. Rebuild them with Gradle
(`./gradlew glassboxLibrariesTest`) or run the tests through Gradle.* (Maven: `mvn process-classes`). Copies built
by an older GlassBox, without this record (or with one from before the declaring files were recorded), are never
used either, with a message to rebuild once. Without copies and without a record nothing is checked or warned
about. The check is exact, not a timestamp comparison, and the run is
never blocked. A library recorded in two forms (a project dependency as class directory and as jar) is satisfied by
either on the classpath; a bumped version of one of several libraries is only noticed through its own jar when the
old one is gone or the classpath has none of the recorded ones.

The test sources are hashed *before* the declarations are read from them: Gradle's `glassboxScanTest` snapshots them,
and `glassboxLibrariesTest` takes that snapshot as an input; Maven's `transform` hashes them at the start of the
library step, in `process-classes` by default, which is before `generate-test-sources` (a test source root another
plugin adds in a later phase is not scanned). A save between the snapshot and the scan shows up as stale, never as
fresh. Only `.java` files below the roots count, as the scan reads only those.

IntelliJ checks the opened classes against the main sources when a test run starts, on the EDT and inside a read
action (`OpenedClassesRunExtension`), and that check hashes every main source file. To keep the first run of a session
from paying that, IntelliJ warms the hash cache in the background: when the project opens and whenever the module
roots change (for example a Gradle or Maven import that adds GlassBox), on a pooled thread, for the Gradle or Maven
projects of the modules that use GlassBox. It asks the same question a run asks and drops the answer, so the hashes
are cached; only the lookup of the modules' classpaths is a read action, and it needs no index, so it does not wait
for smart mode. There is no timing rule: a run that starts before the warm-up has finished hashes what is still
missing itself, on the EDT, as it did before the warm-up existed, so on a large project a run right after opening or
importing can hold the UI for as long as hashing the main sources takes.

A custom Gradle build directory (`layout.buildDirectory`), Maven `project.build.directory` or `glassbox.openedClasses`
is found too, as long as it is a direct subdirectory of the project (one outside the project, for example an
absolute path elsewhere on disk, is not found): `glassboxClasses` and `transform` (the Maven goal) write a marker
next to `policy.json` (`<build directory>/glassbox/opened-classes.location`), the opened classes below the project
directory where that is possible, else absolute; a build from before this marker existed, or one that has not run
yet, falls back to the default paths above. The library copies are then read from that same work directory
(`<build directory>/glassbox/libraries/...`) instead of the fixed `build/glassbox/libraries/test.replaced` or
`target/glassbox/libraries/entries`, with the fixed paths as a fallback.

Eclipse's JUnit launches take their classpath from a classpath provider set per launch configuration, which m2e and
Buildship already set; GlassBox would have to rewrite the user's launch configurations to change it. Instead, a run
in a GlassBox project whose test fails with `IllegalAccessError` shows once: *GlassBox: Eclipse runs JUnit tests on
its own compiler output, where nothing is opened, ... Run the tests through Gradle or Maven: Run As > Gradle Test
(Buildship) or Run As > Maven test (m2e).*

## IntelliJ IDEA

Sandbox IDE under `ide/intellij/build`; open `examples/gradle-basic`:

```bash
./gradlew -p ide/intellij runIde
```

Install from the JetBrains Marketplace once listed, or `glassbox-intellij-X.Y.Z.zip` from the
[GitHub release](https://github.com/macstab/glassbox/releases) (`./gradlew -p ide/intellij buildPlugin`) via
*Settings > Plugins > Install Plugin from Disk*. `sinceBuild = "252"` (2025.2); the Plugin Verifier checks 2025.2.4
and 2026.2.1. Active when *Settings > Plugins* lists it enabled; uninstall there, nothing else to remove.

Beyond the matrix: reads `@GlassBoxFor` on parameters and local variables, applies `allow`/`deny`, and *Find
Usages* / *Rename* reach the tests that use a member opened by `@GlassBox` or by a `@GlassBoxFor` in the test, in the
test sources the policy names.

Builds: Gradle projects *Build Tools > Gradle*, *Build and run using:* **Gradle** (the default); Maven projects
*Build Tools > Maven > Runner*, **Delegate IDE build/run actions to Maven**. IntelliJ IDEA's own build (*Build and run
using: IntelliJ IDEA*) compiles tests with plain javac, which rejects every use of an opened member
(*"state has private access in Calc"*), so the build fails before any test runs; the plugin cannot change that
compiler. After such a failed build with errors in the tests of a GlassBox module, the notification *GlassBox: tests
need the Gradle or Maven build* names both settings and opens *Build Tools*.

Tests: *Run tests using: Gradle* (the default for Gradle projects) runs them through Gradle. *Run tests using:
IntelliJ IDEA*, and Maven projects even with *Delegate IDE build/run actions to Maven* (which delegates the build,
not the JUnit run to Surefire), use IntelliJ IDEA's JUnit or TestNG runner; GlassBox puts the opened classes in front
for them, see [Test runs started by the IDE](#test-runs-started-by-the-ide).

## Eclipse

Eclipse IDE for Java Developers, downloaded once into `ide/eclipse/.sandbox`, with the feature, the agent and
the workspace `~/.glassbox/sandbox/eclipse-workspace`; import `examples/gradle-basic` as an existing Gradle
project. `-Pglassbox.eclipseRelease=` overrides the release (default `2026-09`):

```bash
./gradlew :glassbox-eclipse:runEclipse
```

Install from the update site `https://macstab.github.io/glassbox/updates/` (*Help > Install New Software > Add*),
from `glassbox-eclipse-update-site-X.Y.Z.zip` (`:glassbox-eclipse:updateSiteZip`) via *Add > Archive*, or drop `com.macstab.glassbox.eclipse-X.Y.Z.jar` (`:glassbox-eclipse:bundle`) into
`dropins`. The bundle declares lower bounds only, no upper ones (JDT Core 3.47, JDT UI 3.39, Core Runtime 3.35, JFace 3.40,
Workbench 3.140 and so on, the versions the integration test runs on); it needs Java 21
(`Bundle-RequiredExecutionEnvironment`) and is built against JDT Core 3.47.

At startup `AgentSetup` looks for the system property `com.macstab.glassbox.jdt.hooks`. If absent, it copies the
agent to `~/.glassbox/agents/glassbox-jdt-agent-<version>.jar` and offers to add it to `eclipse.ini`, if that file and its folder are writable, and
restart (*Add and Restart*, *Not Now*, or *Don't Ask Again*, which is kept: to be asked again, delete the line
`agentDeclined=true` from `<workspace>/.metadata/.plugins/org.eclipse.core.runtime/.settings/com.macstab.glassbox.eclipse.prefs`
with Eclipse closed, or add the agent by hand as below). If the agent that runs is older than the
one of the plugin (its version is the value of the property, `true` for agents of 1.x), it offers the same *Update and
Restart*, whatever the choice of *Don't Ask Again*. By hand, below `-vmargs`:

```
-javaagent:/path/to/glassbox-jdt-X.Y.Z.jar
```

Active when *Help > About > Installation Details > Configuration* lists `com.macstab.glassbox.jdt.hooks=<version>`.
Uninstall the feature, remove the `-javaagent` line and the copy in `~/.glassbox/agents`. The code mining follows
*Preferences > Java > Editor > Code Minings*. Run tests through Buildship (*Run As > Gradle Test*) or m2e (*Run As >
Maven test*); *Run As > JUnit Test* runs Eclipse's own output, see
[Test runs started by the IDE](#test-runs-started-by-the-ide).

## VS Code

Installs the packaged extension and `redhat.java` into a separate profile (user data in
`~/.glassbox/sandbox/vscode`) and opens `examples/gradle-basic`. Needs `code`
and `npm` on the `PATH` (or `-Pglassbox.code=`, `-Pglassbox.npm=`); answer the prompt with *Add*:

```bash
./gradlew :glassbox-jdtls:runVsCode
```

Install from the VS Code Marketplace or Open VSX (`macstab.glassbox-java`) once listed, or `glassbox-X.Y.Z.vsix` via
*Extensions > Install from VSIX*; build it with `./gradlew :glassbox-jdt:shadowJar :glassbox-jdtls:bundle` and
`npm run package` in `ide/vscode`. Requires VS Code 1.98 and `redhat.java`.

On activation the extension copies its agent to `~/.glassbox/agents/glassbox-jdt-X.Y.Z.jar` and, unless
`java.jdt.ls.vmargs` names it, asks *Add*, *Not Now* or *Don't Ask Again*; the agent always goes into the user settings, never into the
workspace's (a path that exists on one machine only, in a file that is often committed). For an older GlassBox agent in the user
settings it asks *Update* / *Not Now*, and for one an older extension put into the workspace settings *Move* / *Not Now*:
the agent and the other arguments of the workspace value move into the user settings. A workspace value of
`java.jdt.ls.vmargs` (for example a committed `.vscode/settings.json` with `-Xmx2G`) replaces the user value
completely, VS Code does not merge them, so the language server would start without the agent: the extension asks
*Move* / *Not Now* / *Don't Ask Again* to append the workspace arguments to the user value (in their order, so the
workspace values still win; a collector such as `-XX:+UseG1GC` replaces the one of the user value, since the JVM refuses
two; with the agent) and remove the workspace value. Declining warns that GlassBox is not active in this workspace; *Don't Ask Again*
is remembered per workspace. *GlassBox: Add the agent to the Java language server*
and *GlassBox: Remove the agent from the Java language server* change it later, also after *Don't Ask Again*; removing
it clears the user value again if only the default arguments of the Java extension are left. By hand, appended:

```json
"java.jdt.ls.vmargs": "-XX:+UseParallelGC -Xmx2G -javaagent:/path/to/glassbox-jdt-X.Y.Z.jar"
```

Active when the setting names the agent and the window was reloaded since. Uninstall: the
remove command, *Java: Clean Java Language Server Workspace*, then the extension. The fixes, completion, CodeLens
and diagnostics run inside jdt.ls (`server/com.macstab.glassbox.jdtls.jar`, `contributes.javaExtensions`). *Test
Runner for Java* runs the output of jdt.ls; GlassBox resolves every Java launch
(`resolveDebugConfigurationWithSubstitutedVariables`) and, for one with the project's test output on its class path,
asks jdt.ls (`glassbox.testClasspath`) for the opened classes in front, see
[Test runs started by the IDE](#test-runs-started-by-the-ide). jdt.ls does not run Gradle or Maven, so run
`./gradlew glassboxClasses` or `mvn process-classes` after changing main code.

## NetBeans

Apache NetBeans, downloaded once into `ide/netbeans/.sandbox`, with the module in a user directory of its own,
started on JDK 25 with the agent; open `examples/gradle-basic`. `-Pglassbox.netbeansRelease=` overrides the
release (default `32`):

```bash
./gradlew :glassbox-netbeans:runNetBeans
```

Install from the NetBeans Plugin Portal once listed, or `com-macstab-glassbox-netbeans-X.Y.Z.nbm`
(`:glassbox-netbeans:nbm`) via *Tools > Plugins > Downloaded > Add Plugins*. Built against `RELEASE320`
(NetBeans 32), `Java > 21`.

At startup `AgentCheck` looks for `com.macstab.glassbox.javac.hooks`. If absent, the notification *GlassBox: the
javac agent is not active* offers to copy the agent to `~/.glassbox/agents/glassbox-javac-agent-<hash>.jar` and add
it to `netbeans_default_options` in the `etc/netbeans.conf` the launcher reads last that has that line: the user
directory's if it has one (its line replaces the installation's), else the installation's; restart. If that file
cannot be written, the notification says to add the option yourself; the agent is not put into the other file, where
it would never start. The notification of an agent older than the module's offers the update, and the one for a missing
agent has *Don't Ask Again* (kept: to be asked again, delete the line `agentDeclined=true` from
`<userdir>/config/Preferences/com/macstab/glassbox/netbeans.properties` with NetBeans closed, or add the agent by hand
as below). A `netbeans.conf` without a `netbeans_default_options` line (the user directory's
usually has none) is left alone, and the notification says to add the option yourself. So does a line the plugin
cannot rewrite safely (a value built from other variables, say): it is the line the launcher uses, so the agent is not
put into the other file. Double-quoted, single-quoted and plain values, with or without `export`, are edited, and
only the spaces next to the agent option change. By hand:

```
netbeans_default_options="... -J-javaagent:/path/to/glassbox-javac-agent-X.Y.Z.jar"
```

Active when that notification stays away and the input arguments in `var/log/messages.log` contain the agent.
Uninstall in *Tools > Plugins > Installed*, then remove the `-J-javaagent` entry and the copy in
`~/.glassbox/agents`. *Installed* groups plugins in the user directory as *User Installed Plugins*; tick **Show
Details** to see GlassBox itself. The glyph's look: *Tools > Options > Fonts & Colors > Annotations*.

### Agent jars in `~/.glassbox/agents`

Each IDE keeps its own copy, named by its own scheme: Eclipse `glassbox-jdt-agent-<version>.jar`, VS Code
`glassbox-jdt-<version>.jar`, NetBeans `glassbox-javac-agent-<hash>.jar`. GlassBox never deletes one: another
installation (a second NetBeans, the user settings of VS Code) may still point at an older file. Once nothing
points at a version any more, delete its jar by hand.

## Agent limits

`JdtAccess` and `JavacAccess` apply the build's rules with two simplifications: `@GlassBoxFor` is read from fields
and the test class (`type`, `typeName`, container), not from parameters or locals; access kinds (`allow`, `deny`)
are left to the build, so the editor can show fewer errors than the build.

Both compilers check an import outside of every class, javac before it has read the annotations of the file's
classes, ECJ by the package alone, so an import of a member or nested type of a non-public opened type (`import
static com.acme.sdk.Client.Session.create;`) stays an error in Eclipse, VS Code and NetBeans, also in the test class
the build opens it for; write the type's name at the use instead (`Client.Session.create()`). A member reached
without the type's name (`client.session().close()`, `client.session()::close`) is decided for the class around it,
as in the build.

javac reads the annotations of a class file only once it has completed the class, so in NetBeans three cases stay
errors that the build accepts: a nested type opened by its outer class's `@GlassBox(all = true)` or `types = true`
when the file names the outer class first by its qualified name (import the outer class instead); with
`@GlassBoxFor(inherited = true)`, a private method of a superclass called through the subclass (`client.helper()`;
javac does not take a private method for a member of the subclass, so call it on the superclass,
`((Base) client).helper()`; a private field and protected and package-private members are opened); and a
`typeName` in a package the compilation has not read yet (use `type = X.class`). `inherited = true` works below
source 9 too: the declared type comes from `type` or from the annotated field, and only a `typeName` is looked up
by name.

ECJ replaces the sealed supertype of an anonymous class with `Object` after reporting it, so an anonymous subclass
of an `unseal = true` type stays an error; use a named nested or local class. `ScopeGuardWeaver` guards
`SourceTypeBinding.setSuperClass` / `setSuperInterfaces` against
[eclipse-jdt/eclipse.jdt.core#5821](https://github.com/eclipse-jdt/eclipse.jdt.core/issues/5821) (3.46, still in
3.47): a local or anonymous subclass of a sealed type compiled earlier in the same run throws a
`NullPointerException`; the guard completes the binding and the compiler reports a normal problem.

OSGi bundles, NetBeans module class loaders and `jdk.compiler` do not see the agent. Each woven class's static
initializer loads `JdtHook` or `JavacHook` reflectively from the system class loader and keeps its method handles
in `glassbox$hooks`: no class loader delegation, no module readability. Handles never go into system properties,
which tools copy as `String`s (NetBeans then fails to create its default Java platform); only the markers
`com.macstab.glassbox.jdt.hooks` and `com.macstab.glassbox.javac.hooks`, with the version of the agent jar as value, do. NetBeans hides
`javax.lang.model`, `javax.tools` and `com.sun.source` from nb-javac and gives it its own copies, so
`CompilerBridge` defines `JavacAccess` again in a class loader below the compiler's. The javac agent has no
`agentmain`; it must be on the command line.

## Troubleshooting

| Symptom | Cause | Fix |
|---|---|---|
| *"has private access"* / *"is not visible"* in a test | File outside a test source root | Main code keeps every error; move it to a test root |
| Same | Member not opened | `@GlassBox` on it or its class (`all`, `fields`, `methods`, `constructors`), or a matching `@GlassBoxFor` |
| Same | Agent not running | Check `eclipse.ini` (below `-vmargs`), `java.jdt.ls.vmargs` then *Clean Java Language Server Workspace*, or `netbeans_default_options` |
| Same | `testClasses`, `testPackages`, `visibility` or project `access` rules | The build reports it too (`GB0201`, `GB0202`, `GB0206`); build once so the editor reads `policy.json` |
| Same, outside IntelliJ | `@GlassBoxFor` on a parameter or local | Declare it on a field or the test class |
| No agent dialog in Eclipse | `eclipse.ini` or its folder not writable | Add the line by hand |
| Eclipse compiles with its own runtime | SDKMAN and Gradle toolchain JDKs are not detected | Register them in *Installed JREs*; set Buildship's Java home |
| Eclipse or jdt.ls refuses to import a project | Workspace directory inside the project | Keep the workspace outside |
| `IllegalAccessError` at test runtime | Tests ran on IDE compiler output | Run them with Gradle or Maven |
| No quick fix | Not test code, or a JDK type | JDK classes are never opened |
| No reflection rewrite | Member name not a literal, target type not named, or no `setAccessible(true)` on the same variable; in IntelliJ also a checked exception of the target that the direct call would leave unhandled, a target GlassBox cannot open (a JDK class, an interface member) and a target whose `@GlassBox` does not allow the test class (`testClasses`) | Use a literal and a named type; catch the exception or declare it in `throws`; widen the `@GlassBox` |
| Need each decision | | `-Dglassbox.debug=true` next to the agent (`-J-D...` in NetBeans) prints to standard error: Eclipse's terminal, the jdt.ls output channel, `var/log/messages.log` |

Report problems at https://github.com/macstab/glassbox/issues with IDE and version, GlassBox version, the access
code and, if possible, the debug output.
