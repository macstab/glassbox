# IDEs

An IDE checks access on the source, not on the opened classes the build produces: without GlassBox support every
use of an opened member in a test is an error (*"applyDiscount(BigDecimal) has private access in
PriceCalculator"*), although the build compiles and runs the test.

**Run tests with Gradle or Maven in every IDE.** Only the build plugins produce the opened classes; output the IDE
compiles itself is not opened, and a test run on it fails with `IllegalAccessError`.

## Mechanism

The access decision belongs to the compiler the editor runs.

- IntelliJ IDEA has an extension point for it: `GlassBoxErrorFilter` implements
  `com.intellij.java.codeserver.highlighting.JavaErrorFilter` (`com.intellij.lang.java.javaErrorFilter`) and drops
  the `ACCESS_*`, inaccessible-type and `CLASS_EXTENDS_SEALED_*` errors the rules allow. Fixes come through
  `JavaErrorFixProvider`; completion, gutter icons and inspections through the regular plugin APIs. No agent.
- Eclipse and VS Code (jdt.ls of *Language Support for Java by Red Hat*) compile with ECJ, NetBeans with nb-javac.
  Neither has such an extension point, and hiding a marker afterwards leaves completion and navigation broken. A
  Java agent wraps the compiler's own checks as its classes load: `ide/jdt` (`glassbox-jdt`) wraps `canBeSeenBy`
  of the ECJ bindings, `SourceTypeBinding.isNestmateOf` and `ProblemReporter.sealedSupertypeDoesNotPermit`;
  `ide/javac-agent` (`glassbox-javac-agent`) wraps `Resolve.isAccessible` and `Log.report(JCDiagnostic)`. Both
  share `HookLoader` from `ide/agent-core`. The fixes, reflection rewrite, completion, declaration checks and use
  counts come from one engine on the JDT DOM, `ide/jdt-fixes`, used by `ide/eclipse`, by the jdt.ls bundle
  `ide/jdtls` and by `ide/netbeans`.

A wrapped check only turns a rejected access into an allowed one and returns the compiler's own result on any
failure. The woven classes are internal, so integration tests pin each supported compiler: ECJ 3.47 in a headless
Eclipse and in jdt.ls 1.63.0, javac on JDK 17, 21, 25 and 27, nb-javac `jdk-27+26` and NetBeans 32.

Test code is decided as in the build: a file below a test source root in `build/glassbox/policy.json` or
`target/glassbox/policy.json` (written on every build). Before the first build the agents use
`src/<set>/(java|kotlin|groovy|scala)/` with `<set>` other than `main`; IntelliJ and the fix engine use the IDE's
own test roots (`test="true"` in `.classpath`). Main code keeps every access error.

## Features

| | IntelliJ IDEA | Eclipse | VS Code | NetBeans |
|---|---|---|---|---|
| Access errors removed in tests | error filter | agent | agent in jdt.ls | agent |
| Tests extend a type opened with `unseal = true` | yes | named classes only | named classes only | yes |
| Fix: `@GlassBox` for all tests | Alt+Enter | Ctrl+1 | Ctrl+. | Alt+Enter |
| Fix: `@GlassBox` only for this test class | yes | yes | yes | yes |
| Fix: `@GlassBoxFor` for a library member | yes | yes | yes | yes |
| Fix: *Add missing GlassBox attributes* (GB0110, GB0112) | Alt+Enter, template | Ctrl+1 assist, linked mode | Ctrl+., snippet | Alt+Enter, caret in first placeholder |
| Reflection to plain Java | intention, inspection | quick assist | *Refactor...* | hint |
| Find reflection usages in test code | *Tools* menu | *Search* menu | Command Palette | *Source* menu |
| Completion of opened members | yes | yes | yes | yes |
| Completion of members not opened yet, opened when chosen | yes | no | yes | yes |
| Opened members marked | gutter icon, click lists tests | code mining `N uses in tests`, info marker | CodeLens `N uses in tests` | glyph, `N uses in tests` as tooltip |
| Declaration checks with rule ids (GB0101 to GB0212) | inspections | problem markers | diagnostics | hints |

The fixes read *Open 'Calc.state' for tests with @GlassBox*, *Open 'Calc.state' only for CalcTest with @GlassBox*
(adds `testClasses`) and *Open 'Client.reset()' for this test class with @GlassBoxFor*. A new declaration gets a
reason to refine (*used directly by CalcTest*); a `@GlassBoxFor` on a name like `password`, `token` or `secret`
also gets `risk = Risk.HIGH`. An existing `@GlassBoxFor` is extended. JDK types (`java.*`, `javax.*`, `jdk.*`) get
no fix.

Fixes and the reflection rewrite write what the build will require, as empty placeholders to fill, never an
invented reason: `value = ""` (`reason = ""` on `@GlassBoxFor`) and `until = ""` when the project's
[`requiredAttributes`](configuration.md) list them, and `accept` with `value = ""` for a conflict the IDE finds for
certain: a framework annotation on the element or its class (`GlassBox.FRAMEWORK`, also on `@GlassBoxFor`), or a
subclass of the project that would override the opened method (`GlassBox.OVERRIDE`: the subclass is test code, the
method is `final`, or its own file calls it). Other conflicts (default methods, calls from elsewhere in the package,
library subclasses) are left to the build. *Add missing GlassBox attributes* completes an existing declaration the
same way: missing attributes go to the end, the caret into the first placeholder.

The rewrite handles Spring `ReflectionTestUtils` (`setField`, `getField`, `invokeMethod`), commons-lang3
`FieldUtils`, `MethodUtils`, `ConstructorUtils`, Mockito's and PowerMock's `Whitebox`, and `getDeclaredField` /
`getDeclaredMethod` / `getDeclaredConstructor` with `setAccessible(true)` and `Class.forName`. It opens each target
in the same edit, drops needless casts, unwraps `try`/`catch` of reflective exceptions and removes unused imports:

```java
int state = (int) ReflectionTestUtils.getField(calc, "state");  // before
int state = calc.state;                                          // after; Calc gets @GlassBox private int state;
```

*GlassBox: Find Reflection Usages* lists every place in test code the rewrite handles, each with the rewrite:

- IntelliJ IDEA (*Tools*, *Find Action*): runs the inspection over the project; the results view rewrites one place
  or, with *Fix all*, every place.
- Eclipse (*Search*, *Quick Access*): problem markers in the workspace's test code, shown in the *Problems* view;
  *Quick Fix* (Ctrl+1) rewrites. Markers stay until the next search or their quick fix.
- VS Code (*GlassBox: Find reflection usages* in the Command Palette): diagnostics in the *Problems* view with the
  rewrite as quick fix; a changed file is checked again.
- NetBeans (*Source*): the places in the open projects in the *Output* window; a click opens one, where the hint
  offers the rewrite.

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
Usages* / *Rename* reach the tests. Gradle projects: *Build Tools > Gradle*, build and run tests using **Gradle**
(the default). Maven projects: *Build Tools > Maven > Runner*, **Delegate IDE build/run actions to Maven**.

## Eclipse

Eclipse IDE for Java Developers, downloaded once into `ide/eclipse/.sandbox`, with the feature, the agent and
the workspace `~/.glassbox/sandbox/eclipse-workspace`; import `examples/gradle-basic` as an existing Gradle
project. `-Pglassbox.eclipseRelease=` overrides the release (default `2026-09`):

```bash
./gradlew :glassbox-eclipse:runEclipse
```

Install from the update site `https://macstab.github.io/glassbox/updates/` (*Help > Install New Software > Add*),
from `glassbox-eclipse-update-site-X.Y.Z.zip` (`:glassbox-eclipse:updateSiteZip`) via *Add > Archive*, or drop `com.macstab.glassbox.eclipse-X.Y.Z.jar` (`:glassbox-eclipse:bundle`) into
`dropins`. The bundle declares no version ranges; it needs Java 21 (`Bundle-RequiredExecutionEnvironment`) and is
built against JDT Core 3.47.

At startup `AgentSetup` looks for the system property `com.macstab.glassbox.jdt.hooks`. If absent, it copies the
agent to `~/.glassbox/agents/glassbox-jdt-agent-<version>.jar` and offers to add it to a writable `eclipse.ini` and
restart. By hand, below `-vmargs`:

```
-javaagent:/path/to/glassbox-jdt-X.Y.Z.jar
```

Active when *Help > About > Installation Details > Configuration* lists `com.macstab.glassbox.jdt.hooks=true`.
Uninstall the feature, remove the `-javaagent` line and the copy in `~/.glassbox/agents`. The code mining follows
*Preferences > Java > Editor > Code Minings*. Run tests through Buildship or m2e (*Run As > Maven test*).

## VS Code

Installs the packaged extension and `redhat.java` into a separate profile (user data in
`~/.glassbox/sandbox/vscode`) and opens `examples/gradle-basic`. Needs `code`
and `npm` on the `PATH` (or `-Pglassbox.code=`, `-Pglassbox.npm=`); answer the prompt with *This Workspace Only*:

```bash
./gradlew :glassbox-jdtls:runVsCode
```

Install from the VS Code Marketplace or Open VSX (`macstab.glassbox-java`) once listed, or `glassbox-X.Y.Z.vsix` via
*Extensions > Install from VSIX*; build it with `./gradlew :glassbox-jdt:shadowJar :glassbox-jdtls:bundle` and
`npm run package` in `ide/vscode`. Requires VS Code 1.90 and `redhat.java`.

On activation the extension copies its agent to `~/.glassbox/agents/glassbox-jdt-X.Y.Z.jar` and, unless
`java.jdt.ls.vmargs` names it, asks *For All Projects*, *This Workspace Only*, *Not Now* or *Never*; for an older
GlassBox agent in the setting it asks *Update* / *Not Now*. *GlassBox: Add the agent to the Java language server*
and *GlassBox: Remove the agent from the Java language server* change it later. By hand, appended:

```json
"java.jdt.ls.vmargs": "-XX:+UseParallelGC -Xmx2G -javaagent:/path/to/glassbox-jdt-X.Y.Z.jar"
```

Active when the setting (user or workspace) names the agent and the window was reloaded since. Uninstall: the
remove command, *Java: Clean Java Language Server Workspace*, then the extension. The fixes, completion, CodeLens
and diagnostics run inside jdt.ls (`server/com.macstab.glassbox.jdtls.jar`, `contributes.javaExtensions`). Run
tests with the Gradle or Maven task, not *Test Runner for Java*, which runs jdt.ls output.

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
it to `netbeans_default_options` in `etc/netbeans.conf` (the installation's if writable, else the user directory's
copy); restart. By hand:

```
netbeans_default_options="... -J-javaagent:/path/to/glassbox-javac-agent-X.Y.Z.jar"
```

Active when that notification stays away and the input arguments in `var/log/messages.log` contain the agent.
Uninstall in *Tools > Plugins > Installed*, then remove the `-J-javaagent` entry and the copy in
`~/.glassbox/agents`. *Installed* groups plugins in the user directory as *User Installed Plugins*; tick **Show
Details** to see GlassBox itself. The glyph's look: *Tools > Options > Fonts & Colors > Annotations*.

## Agent limits

`JdtAccess` and `JavacAccess` apply the build's rules with two simplifications: `@GlassBoxFor` is read from fields
and the test class (`type`, `typeName`, container), not from parameters or locals; access kinds (`allow`, `deny`)
are left to the build, so the editor can show fewer errors than the build.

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
`com.macstab.glassbox.jdt.hooks=true` and `com.macstab.glassbox.javac.hooks=true` do. NetBeans hides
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
| No agent dialog in Eclipse | `eclipse.ini` not writable | Add the line by hand |
| Eclipse compiles with its own runtime | SDKMAN and Gradle toolchain JDKs are not detected | Register them in *Installed JREs*; set Buildship's Java home |
| Eclipse or jdt.ls refuses to import a project | Workspace directory inside the project | Keep the workspace outside |
| `IllegalAccessError` at test runtime | Tests ran on IDE compiler output | Run them with Gradle or Maven |
| No quick fix | Not test code, or a JDK type | JDK classes are never opened |
| No reflection rewrite | Member name not a literal, target type not named, or no `setAccessible(true)` on the same variable | Use a literal and a named type |
| Need each decision | | `-Dglassbox.debug=true` next to the agent (`-J-D...` in NetBeans) prints to standard error: Eclipse's terminal, the jdt.ls output channel, `var/log/messages.log` |

Report problems at https://github.com/macstab/glassbox/issues with IDE and version, GlassBox version, the access
code and, if possible, the debug output.
