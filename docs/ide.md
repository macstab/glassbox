# IDEs

IDEs check access on the **source code**, not on the opened classes. Without GlassBox support they show errors
such as *"applyDiscount(BigDecimal) has private access in PriceCalculator"* for every use of an opened member in a
test, although the build compiles and runs the tests.

GlassBox ships support for the four primary Java IDEs. Each one removes the access errors where the build
allows the access (IntelliJ IDEA: exactly; Eclipse, VS Code and NetBeans: with the limits of the agent, see
[below](#limits-of-the-agents-eclipse-vs-code-netbeans)), offers fixes that open a member, and rewrites
reflection in tests into plain Java:

| | IntelliJ IDEA | Eclipse | VS Code | NetBeans |
|---|---|---|---|---|
| No false access errors in tests | plugin | agent (set up by the plugin) | agent (set up by the extension) | agent (set up by the plugin) |
| Main code keeps every access error | ✓ | ✓ | ✓ | ✓ |
| Tests extend sealed types opened with `unseal = true` | ✓ | ✓ (agent) | ✓ (agent) | ✓ (agent) |
| Quick fix: open with `@GlassBox` / `@GlassBoxFor` | ✓ | ✓ (Ctrl+1) | ✓ (Ctrl+.) | ✓ (Alt+Enter) |
| Reflection → plain Java, targets opened | ✓ intention + inspection | ✓ quick assist (Ctrl+1) | ✓ *Refactor…* | ✓ hint |
| Completion of opened members | ✓ | ✓ (agent) | ✓ (agent) | ✓ (agent) |
| Completion of members not opened yet, opening them when chosen | ✓ | – | ✓ | ✓ |
| Opened members marked, with their uses in tests | ✓ gutter icons | ✓ code mining (`N uses in tests`, click shows them) and info marks | ✓ CodeLens (`N uses in tests`, click shows them) | ✓ glyph in the margin (`N uses in tests` as tooltip) |
| Declaration checks with rule ids while typing (`@GlassBox`, `@GlassBoxFor` patterns, misplaced test API) | ✓ inspections | ✓ problems | ✓ diagnostics | ✓ hints |

All of them recognize the same reflective shapes: Spring `ReflectionTestUtils` (`setField`, `getField`,
`invokeMethod`), commons-lang3 `FieldUtils`, `MethodUtils`, `ConstructorUtils`, Mockito's and PowerMock's
`Whitebox`, and the JDK pattern `getDeclaredField` / `getDeclaredMethod` / `getDeclaredConstructor` with
`setAccessible(true)`, `Class.forName` for nested classes, for fields, methods, constructors, private nested
classes and enums. The rewrite opens every target in the same step (`@GlassBox` in your main code,
`@GlassBoxFor` for library classes), drops casts the direct access makes unnecessary, unwraps `try`/`catch` of
reflective exceptions and removes imports that became unused. For example

```java
ReflectionTestUtils.setField(calc, "state", 3);
int state = (int) ReflectionTestUtils.getField(calc, "state");
```

becomes

```java
calc.state = 3;
int state = calc.state;
```

with `@GlassBox private int state;` in `Calc`.

**Run tests with Gradle or Maven in every IDE.** The classes an IDE compiles itself are not opened; only the
GlassBox build plugins produce the opened copies the tests run against.

## Why the integrations differ

An access error is decided by the compiler the IDE runs in the editor, so each integration has to reach
that compiler.

- **IntelliJ IDEA** analyses code with its own engine and offers an extension point for exactly this:
  a Java error filter (`JavaErrorFilter`) decides which compiler errors are shown. The plugin removes the
  access errors the build allows and adds completion, gutter icons, inspections and fixes through the
  regular plugin APIs. Nothing in the IDE is changed; this is a plain IntelliJ plugin.
- **Eclipse and VS Code** compile with the Eclipse compiler (ECJ) — VS Code through the Eclipse JDT
  language server of *Language Support for Java by Red Hat*. **NetBeans** compiles with its own javac
  (nb-javac). Neither compiler has an extension point for access decisions: they report an access error
  before any plugin sees it, and a plugin can only hide the marker afterwards, not make the code compile
  for completion, navigation and quick fixes. So a **Java agent** started with the IDE adds the one
  missing decision: when the compiler is about to reject an access, it asks the GlassBox rules whether
  the build allows it. Everything else (fixes, the reflection rewrite, declaration checks, markers) uses
  the regular plugin APIs of each IDE, and the plugins set up the agent for you, with your consent.
- The agents change compiler classes as they load (bytecode weaving) and call back into GlassBox through
  method handles. That is not an official API, so each supported compiler version is covered by the
  integration tests (ECJ in the Eclipse and language-server tests, javac on JDK 17 to 27). The agent
  only ever turns a rejected access into an allowed one where the build allows it, and falls back to the
  compiler's own result on any failure.

## IntelliJ IDEA

**Try it from the repository**: IntelliJ IDEA with the plugin in a sandbox (downloaded once), then *File → Open*
and choose `examples/gradle-basic`:

```bash
./gradlew -p ide/intellij runIde
```

**Install** (declared minimum IntelliJ IDEA 2025.2, `sinceBuild = "252"`; CI builds and tests the plugin against
2026.2): download `glassbox-intellij-X.Y.Z.zip` from the [GitHub release](https://github.com/macstab/glassbox/releases)
once published, or build it with `./gradlew -p ide/intellij buildPlugin`; then *Settings → Plugins → ⚙ → Install
Plugin from Disk…*.

**What it does**

- **Access errors** disappear in **test sources** where the GlassBox build allows the access, decided by the same
  rule engine as the build:
  - `@GlassBox`: the element's `visibility`, its `testClasses`/`testPackages` rules and its `allow`/`deny`
    access kinds, and type-level selections (`all`, `fields`, `methods`, `constructors`),
  - `@GlassBoxFor`: declarations on fields, parameters, local variables and the test class (`type`, `typeName`,
    container); the declaring class, its nested, local and anonymous classes, lambdas and subclasses; the
    patterns, `inherited`, `visibility` and `allow`/`deny`,
  - the project's `access` rules, read from `build/glassbox/policy.json` or `target/glassbox/policy.json` once the
    build has written it.

  Main code keeps every access error, so the editor shows what the build reports.
- **Quick fixes** on an access error in a test (Alt+Enter): *Open 'Calc.state' for tests with @GlassBox*
  annotates the member in your main code; for a class of a library, *Open 'Client.reset()' for this test class with
  @GlassBoxFor* declares the access on the field the member is reached through, or on the test class
  (constructors always on the class). An existing `@GlassBoxFor` is extended rather than duplicated.
  The fix with `@GlassBox` has a narrower alternative, *Open 'Calc.state' only for CalcTest with @GlassBox*, which
  adds `testClasses = "CalcTest"`. Every new declaration starts with a reason to refine (*used directly by
  CalcTest*); a `@GlassBoxFor` on what looks like a secret (`password`, `token`, a `char[]` field, …) also gets
  `risk = Risk.HIGH`.
- **Reflection → plain Java**: the inspection *Reflection that GlassBox can replace* highlights reflective access in
  tests; the intention *Replace reflection with direct access to … (GlassBox)* rewrites it.
- **Code completion** offers opened members, marked *(GlassBox)*, and below them the members a test cannot use
  yet, greyed and marked *(not opened: choosing it opens it with @GlassBox)*: choosing one inserts it and opens it
  like the quick fix.
- **Gutter icons** on opened members (*Opened for tests by @GlassBox* and the reason); a click lists the tests that
  use the member. *Find Usages* and *Rename* include the tests too.
- **Inspections** *GlassBox declaration problems*, the checks of the build with their rule ids: `@GlassBox` in
  main code (unsupported targets, invalid values, denied targets and members, `accept` without a reason) and
  `@GlassBoxFor` in test code (patterns that match nothing, members only in a superclass, `var` and JDK types,
  non-literal values); *GlassBox test API in main code* (`@GlassBoxFor` and the test API outside test sources,
  rule `GB0212`).

**Build and run with Gradle or Maven.** IntelliJ's own compiler does not open classes:

- Gradle projects: *Settings → Build, Execution, Deployment → Build Tools → Gradle*: *Build and run using* and
  *Run tests using* **Gradle** (the default for Gradle projects).
- Maven projects: *Settings → Build, Execution, Deployment → Build Tools → Maven → Runner*: enable **Delegate IDE
  build/run actions to Maven**.

**Uninstall**: *Settings → Plugins* → uninstall GlassBox. It is a plain IntelliJ plugin with no agent to set up
or remove.

## Eclipse

Eclipse (declared minimum 2025-03, the platform bundle versions it is compiled against; CI downloads and tests
against 2026-09 by default, `-Pglassbox.eclipseRelease`) compiles with the Eclipse compiler. The GlassBox plugin
brings the fixes; the **GlassBox JDT agent** it contains teaches the compiler the GlassBox rules.

**Try it from the repository**: Eclipse with the plugin and the agent in a sandbox (downloaded once; workspace
`~/.glassbox/sandbox/eclipse-workspace`), then *File → Import → Gradle → Existing Gradle Project* and choose
`examples/gradle-basic`:

```bash
./gradlew :glassbox-eclipse:runEclipse
```

**Install**: download `glassbox-eclipse-update-site-X.Y.Z.zip` from the
[GitHub release](https://github.com/macstab/glassbox/releases) once published, or build it with
`./gradlew :glassbox-eclipse:updateSiteZip` into `ide/eclipse/build/update-site`. Then *Help → Install New
Software… → Add… → Archive…* and choose that file, check *GlassBox* and finish the
wizard; Eclipse asks to restart. (The plugin jar alone, `com.macstab.glassbox.eclipse-X.Y.Z.jar`, also works in the
`dropins` folder.) At the next
start the plugin checks whether the agent runs; if not, it offers to add it to `eclipse.ini` and to restart. To do
it by hand, add below `-vmargs` in `eclipse.ini`:

```
-javaagent:/path/to/glassbox-jdt-X.Y.Z.jar
```

(`glassbox-jdt-<version>.jar`, built with `./gradlew :glassbox-jdt:shadowJar` into `ide/jdt/build/libs`, or the
copy inside the plugin, `lib/glassbox-jdt-agent.jar`.)

**What it does**

- **Access errors** disappear in test sources where the rules allow the access (see the limits below).
- **Quick fix** (Ctrl+1) on *"… is not visible"* in a test: *Open 'Calc.state' for tests with @GlassBox* and *Open
  'Client.reset()' for this test class with @GlassBoxFor*, as in IntelliJ.
- **Quick assist** (Ctrl+1) on reflective access in a test: rewrites it into plain Java and opens the targets.
- **Opened members** carry an info mark and, like JDT's *N references*, a line above them: *Opened for tests by
  @GlassBox · 2 uses in tests*; a click shows the references. The line follows *Preferences → Java → Editor → Code
  Minings* (*Enable code minings*).
- **Declaration problems**, the checks of the build with their rule ids, reported as problem markers on
  `@GlassBox` and `@GlassBoxFor`.

Test sources are the test source directories the build names (in `build/glassbox/policy.json` or
`target/glassbox/policy.json`, written on every build); before the first build, the folders marked as test
sources (`test="true"` in `.classpath`, which Buildship and m2e set for Gradle and Maven projects). Run tests with Gradle (Buildship) or Maven (m2e: *Run As → Maven test*).

**Uninstall / remove the agent**: uninstall the GlassBox feature (*Help → About Eclipse IDE → Installation
Details*), then remove the `-javaagent:…glassbox-jdt…` line below `-vmargs` in `eclipse.ini` by hand; also
remove the copy under `~/.glassbox/agents` if you want nothing left on disk.

## VS Code

VS Code uses the Eclipse JDT language server of *Language Support for Java by Red Hat*.

**Try it from the repository**: VS Code with the packaged extension and the Red Hat Java extension in a sandbox
profile, opening `examples/gradle-basic` (needs `code` and `npm` on the PATH, or `-Pglassbox.code=…`
`-Pglassbox.npm=…`):

```bash
./gradlew :glassbox-jdtls:runVsCode
```

**Install** the GlassBox extension: download `glassbox-X.Y.Z.vsix` from the
[GitHub release](https://github.com/macstab/glassbox/releases) once published, or build it with
`npm run package` in `ide/vscode` after `./gradlew :glassbox-jdt:shadowJar :glassbox-jdtls:bundle`; then
*Extensions → … → Install from VSIX…*.

**What it does**

- On activation it asks whether to add its bundled agent to `java.jdt.ls.vmargs`, for all projects (user
  settings) or for this workspace only, and offers to reload the window. *Never* stops asking; the commands
  *GlassBox: Add the agent to the Java language server* and *… Remove the agent …* change it later. After an
  update of the extension, if the setting still points to an older GlassBox agent, it asks whether to update it
  to the new one (*Update* / *Not Now*). Without the extension, add the agent yourself, appended to the existing
  arguments:

  ```json
  "java.jdt.ls.vmargs": "-XX:+UseParallelGC -Xmx2G -javaagent:/path/to/glassbox-jdt-X.Y.Z.jar"
  ```

- **Quick fixes** (Ctrl+.) on *"… is not visible"* in a test, with the same labels as in Eclipse and IntelliJ:
  *Open 'Calc.state' for tests with @GlassBox*, the narrower *Open 'Calc.state' only for CalcTest with @GlassBox*,
  and *Open 'Client.reset()' for this test class with @GlassBoxFor*. As in IntelliJ, a new declaration starts with
  a reason to refine (*used directly by CalcTest*) and a `@GlassBoxFor` on what looks like a secret gets
  `risk = Risk.HIGH`.
- **Completion** after `value.` also offers the members a test cannot use yet, last in the list and marked
  *(not opened: choosing it opens it with @GlassBox)*: choosing one inserts it and opens it like the quick fix.
- **Refactor… → Replace reflection with direct access**: the reflection rewrite.
- **CodeLens** over every opened member: *Opened for tests by @GlassBox · N uses in tests*; a click shows them.
- **Diagnostics** with the rule ids of the build on `@GlassBox` and `@GlassBoxFor` declarations.

The fixes run inside the language server (the bundle `server/com.macstab.glassbox.jdtls.jar`, contributed
through `javaExtensions`), so they see the project model of the compiler. Test sources are the folders that the
Gradle and Maven support of the language server mark as test sources.

The extension copies its bundled agent to a stable, per-version path outside its own install directory:
`~/.glassbox/agents/glassbox-jdt-X.Y.Z.jar`; that is the path `java.jdt.ls.vmargs` ends up naming, in the user or
the workspace settings depending on what you chose.

**Uninstall / remove the agent**: run the command *GlassBox: Remove the agent from the Java language server*, or
remove the `-javaagent:…glassbox-jdt…` entry from `java.jdt.ls.vmargs` by hand (user or workspace settings), then
*Java: Clean Java Language Server Workspace*.

## NetBeans

NetBeans (32 or newer, which needs JDK 21 or newer; the module itself declares `Java > 21`) compiles in the
editor with javac (nb-javac). The **GlassBox javac agent** teaches it the GlassBox rules; the GlassBox plugin
brings the fixes and the agent setup.

**Try it from the repository**: NetBeans with the plugin and the agent in a sandbox (downloaded once), then *File
→ Open Project* and choose `examples/gradle-basic`:

```bash
./gradlew :glassbox-netbeans:runNetBeans
```

**Install**: download `com-macstab-glassbox-netbeans-X.Y.Z.nbm` from the
[GitHub release](https://github.com/macstab/glassbox/releases) once published, or build it with
`./gradlew :glassbox-netbeans:nbm` into `ide/netbeans/build/nbm`. Then *Tools → Plugins → Downloaded → Add
Plugins…* and choose that file. At the next start the plugin checks
whether the agent runs; if not, a notification offers to add it to `netbeans.conf` and to restart. To do it by
hand, add to `netbeans_default_options` in `etc/netbeans.conf` - the installation's own file if it is writable,
otherwise the user directory's copy (also `etc/netbeans.conf`, under the directory `--userdir` names):

```
-J-javaagent:/path/to/glassbox-javac-agent-X.Y.Z.jar
```

(`glassbox-javac-agent-<version>.jar`, built with `./gradlew :glassbox-javac-agent:shadowJar` into
`ide/javac-agent/build/libs`.)

**What it does**

- **Access errors** disappear in test sources where the rules allow the access (see the limits below).
- **Hint with fixes** (Alt+Enter) on the access errors of a test: open with `@GlassBox` (for all tests or only this
  test class) or `@GlassBoxFor`, with the same labels, the suggested reason and risk, and the same result as in
  Eclipse and VS Code (the fixes come from the same engine).
- **Completion** after `value.` also offers the members a test cannot use yet, greyed and last, marked *(not opened:
  choosing it opens it with @GlassBox)*: choosing one inserts it and opens it like the fix.
- **Hint** on reflective access in tests: rewrites it into plain Java and opens the targets.
- **Glyph in the margin** on every opened member of main code, with *Opened for tests by @GlassBox*, the reason and
  its uses in tests (*· 2 uses in tests*) as tooltip (*Tools → Options → Fonts & Colors → Annotations* changes its
  look).

*Tools → Plugins → Installed* groups every plugin installed into the user directory as *User Installed Plugins*
(NetBeans' Features on Demand); tick **Show Details** to see GlassBox on its own, with version, author and
description.

Run tests with Gradle or Maven, NetBeans' default for both project types.

**Uninstall / remove the agent**: uninstall the plugin (*Tools → Plugins → Installed*), then remove the
`-J-javaagent:…glassbox-javac-agent…` entry from `netbeans_default_options` in `netbeans.conf` by hand (the
installation's or the user directory's copy, whichever has it).

## Limits of the agents (Eclipse, VS Code, NetBeans)

Every editor and agent decides which code is test code the way the build does: by the test source directories the
build wrote into its policy (the configured suites in Gradle, the test source roots in Maven). Before the first build
they fall back to the Gradle and Maven layout: `src/<set>/(java|kotlin|groovy|scala)/` with `<set>` other than `main`.

Compared to the IntelliJ plugin, the compiler agents of this first version:

- read `@GlassBoxFor` from fields and from the test class (`type`, `typeName`, container), not from parameters
  and local variables,
- leave access kinds (`allow`, `deny`) to the build; the editor may show fewer errors than the build,
- Eclipse and VS Code: an **anonymous** subclass of a type opened with `unseal = true` stays an error, because the
  Eclipse compiler replaces the sealed supertype of an anonymous class internally; use a named nested or local
  class in the test. The agent also guards against a defect of the Eclipse compiler, reported against ECJ 3.46
  as [eclipse-jdt/eclipse.jdt.core#5821](https://github.com/eclipse-jdt/eclipse.jdt.core/issues/5821) and still
  present in 3.47 (the version GlassBox builds and tests against):
  a local or anonymous subclass of a sealed type that was compiled earlier in the same run makes
  `SourceTypeBinding.setSuperClass` / `setSuperInterfaces` throw a `NullPointerException`. The agent
  completes the binding instead, so the compiler reports a normal problem and the editor keeps working;
  functionally nothing is lost. The guard becomes unnecessary once that issue is fixed.
- the hooks travel from the agent to the woven compiler as method handles. The woven classes look up the agent's
  hook class (`JdtHook`, `JavacHook`) by reflection in the system class loader and ask it for the handles
  (`HookLoader` in `ide/agent-core`, shared by both agents): that needs neither class loader delegation (OSGi
  bundles and NetBeans' module class loaders do not see the agent) nor module readability. The handles are never put
  into the system properties, which some tools copy as `String`s (NetBeans fails to create its default Java platform
  on any other value); each agent sets only a `String` marker (`com.macstab.glassbox.jdt.hooks=true`,
  `com.macstab.glassbox.javac.hooks=true`).
- NetBeans hides the JDK's compiler APIs (`javax.lang.model`, `javax.tools`, `com.sun.source`) from nb-javac and
  gives it nb-javac's own copies, so nb-javac's symbols are not the `Element`s the agent knows. For such a compiler
  the agent defines its decision code once more, in a class loader below the compiler's, where it sees the
  compiler's API. `NbJavacAgentTest` runs every javac case with nb-javac, loaded that way.

## Troubleshooting

**The editor still shows "… has private access" / "… is not visible" in a test.**

1. Is the file in a test source folder below `src/` (e.g. `src/test/java`)? Main code keeps every error.
2. Is the member opened? `@GlassBox` on it (or on its class with `all`/`fields`/`methods`/`constructors`), or a
   `@GlassBoxFor` on a field of the test class or on the test class whose patterns match it.
3. Does the agent run?
   - Eclipse: the plugin reports it at startup; check `eclipse.ini` for `-javaagent:…glassbox-jdt…` below
     `-vmargs`.
   - VS Code: `java.jdt.ls.vmargs`, in the user or the workspace settings, must contain
     `-javaagent:` followed by the stable agent path, `~/.glassbox/agents/glassbox-jdt-X.Y.Z.jar`; then
     *Java: Clean Java Language Server Workspace*.
   - NetBeans: `netbeans_default_options` in `etc/netbeans.conf` - the installation's own file, or the user
     directory's copy - must contain `-J-javaagent:…glassbox-javac-agent…`.
4. Restrictive `testClasses`, `testPackages`, `visibility` or project `access` rules apply in the editor too: the
   build reports the same access (`GB0201`, `GB0202`, `GB0206`). Run the build once: the editor reads the project
   rules from `build/glassbox/policy.json` or `target/glassbox/policy.json`.
5. Add `-Dglassbox.debug=true` next to the agent (`-J-Dglassbox.debug=true` in NetBeans): every decision and failure
   is printed to the IDE's log (Eclipse: *Error Log* / console of the launch; VS Code: *Output → Java Language
   Server*; NetBeans: `var/log/messages.log`).

**The tests fail at runtime with `IllegalAccessError`.** The IDE ran them with its own compiler output. Run them
with Gradle or Maven (see the settings above).

**The quick fix is not offered.** Fixes are offered in test sources only, for members of your main code and of
libraries; never for JDK classes (`java.*`, `javax.*`, `jdk.*`), which GlassBox does not open.

**The reflection rewrite is not offered.** It needs the member name as a literal (`"state"`, not a variable), a
target type the code names, and, for the JDK pattern, `setAccessible(true)` on the same variable.

**Support**: report problems at https://github.com/macstab/glassbox/issues with the IDE and its version, the
GlassBox version, the code of the access and, if possible, the output of `-Dglassbox.debug=true`.
