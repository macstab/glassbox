# Developing GlassBox

## Requirements

- JDK 25 to run the build; JDK 17, 21 and 27 are provisioned through Gradle toolchains.
- Optional: the newest early-access JDK, `export GLASSBOX_JDK_EA="$(scripts/fetch-ea-jdk.sh)"`.

## Build

```bash
./gradlew unitTests        # stage 1: compile and every module's unit tests on the default JDK
./gradlew check            # stage 1, then the matrix (stage 2) in parallel
./gradlew checkAll         # check, the coverage gate, the IntelliJ plugin and the VS Code extension
./gradlew coverageReport   # build/reports/coverage/html
./gradlew performanceTest  # on an otherwise idle machine
```

Spotless checks the formatting before any test runs. Stage 2 starts only when stage 1 passed, and all of
its parts run in parallel: each Maven variant has its own build directory, each Gradle TestKit cell its own
project directory.

| Stage 2 part | Where |
|---|---|
| Unit tests on JDK 17, 21, 27 and the early-access JDK | every library module (`testJdk17`, `testJdk21`, `testJdk27`, `testJdkEa`) |
| Gradle TestKit tests and the compatibility matrix (Gradle 8.13, 8.14.x and the current 9 release × toolchains 17, 21, 25, 27, EA × configuration cache on and off) | `:glassbox-gradle-plugin:functionalTest` |
| Golden release test of the Gradle examples | `:glassbox-gradle-plugin:functionalTest` |
| Maven invoker integration tests on Maven 3.9 and Maven 4 × JDK 17, 21, 25, 27, EA | `:glassbox-maven-plugin:mavenIt*` |
| Golden release test of the Maven examples | `:glassbox-maven-plugin:mavenExamples` |
| Headless Eclipse with the plugin and the agent on a real workspace | `:glassbox-eclipse:eclipseIntegrationTest` |

CI runs the same two stages as separate jobs (`.github/workflows/build.yml`): stage 1 on Ubuntu and
Windows, then one job per stage 2 part, in parallel, with `-x :unitTests` because stage 1 already passed.

Not in `check`, because it needs Node.js and downloads the Java language server (CI runs it in the VS Code
job): `./gradlew :glassbox-jdtls:jdtlsIntegrationTest` drives the code actions of the VS Code extension over LSP
against the real Eclipse JDT language server with the agent (`-Pglassbox.node=/path/to/node` if `node` is not on
the PATH of the Gradle daemon).

Not in `check` either, because it downloads the NetBeans IDE once (into the Gradle user home) and opens its window
for a few seconds (CI runs it in its own job, under `xvfb-run` on Linux): `./gradlew
:glassbox-netbeans:netbeansIntegrationTest` starts the real NetBeans with the GlassBox module and the javac agent;
a probe module (`ide/netbeans/src/e2e`) compiles test classes the way the editor does (JavaSource, nb-javac in
NetBeans' module class loader, the default Java platform) and the task checks the errors and `messages.log`.
`NbJavacAgentTest`, part of the unit tests, covers nb-javac without the IDE.

Properties: `-Pglassbox.gradleVersions=8.13,9.9.3`, `-Pglassbox.mavenJdks=17,25`,
`-Pglassbox.requireEaJdk=true` (CI), `-Pglassbox.maven4Version=…`.

## Modules

| Module | Content |
|---|---|
| `glassbox-annotation` | `@GlassBox`, `@GlassBoxAudit` |
| `glassbox-api` | `@GlassBoxFor` and its enums, for test code |
| `glassbox-rules` | neutral element model and rule engine, shared by all adapters |
| `glassbox-core` | ASM transformer, dispatch and framework analysis, leak verifier |
| `glassbox-javac` | javac plugin |
| `glassbox-gradle-plugin` | Gradle plugin, shaded with relocated ASM |
| `glassbox-maven-plugin` | Maven plugin, built with the Maven wrapper (descriptor and invoker tests are Maven-native) |
| `ide/jdt` (`glassbox-jdt`) | Java agent for the Eclipse compiler (Eclipse, VS Code); tests run ECJ with and without it |
| `ide/jdt-fixes` (`glassbox-jdt-fixes`) | quick fixes and the reflection rewrite on the Eclipse DOM, shared by Eclipse and VS Code |
| `ide/eclipse` (`glassbox-eclipse`) | Eclipse plugin (OSGi bundle with its libraries): `./gradlew :glassbox-eclipse:bundle` |
| `ide/jdtls` (`glassbox-jdtls`) | bundle of the Java language server for the code actions of VS Code: `./gradlew :glassbox-jdtls:bundle` |
| `ide/javac-agent` (`glassbox-javac-agent`) | Java agent for javac in editors (NetBeans) |
| `ide/netbeans` (`glassbox-netbeans`) | NetBeans plugin: `./gradlew :glassbox-netbeans:nbm` |
| `ide/intellij` | IntelliJ IDEA plugin, a build of its own: `./gradlew -p ide/intellij test buildPlugin` (`-Pglassbox.ideaHome=<IntelliJ IDEA.app>` uses a local IDE instead of downloading it) |
| `ide/vscode` | VS Code extension: `npm test`, `npm run package` (after `./gradlew :glassbox-jdt:shadowJar :glassbox-jdtls:bundle`) |
| `build-logic` | convention plugins |
| `examples` | standalone example builds |

## Conventions

- Java 17 bytecode (`--release 17`) for the libraries (`glassbox-annotation` through `glassbox-maven-plugin`);
  the IDE modules and the IntelliJ plugin compile at `--release 21`. JSpecify nullness annotations, no Lombok.
- `-Xlint:all -Werror` for main code, `-Xdoclint:all -Werror` for Javadoc, google-java-format through Spotless
  (`./gradlew spotlessApply`).
- Error messages name the class, the member and the reason.

## Trying a build locally

Nothing has to be released or signed to try GlassBox in a real project or IDE.

**Libraries and build plugins** into the local Maven repository (`~/.m2`):

```bash
./gradlew publishToMavenLocal
./mvnw -f glassbox-maven-plugin/pom.xml install -Drevision=X.Y.Z -DskipTests -Dinvoker.skip=true
```

- Gradle project: add `mavenLocal()` to `pluginManagement { repositories { ... } }` and to
  `repositories { ... }`, then `id("com.macstab.glassbox") version "X.Y.Z"`. The examples need nothing:
  `./gradlew -p examples/gradle-basic build` uses this repository through a composite build.
- Maven project: the plugin and the libraries resolve from `~/.m2`, for example
  `./mvnw -f examples/maven-basic/pom.xml verify -Dglassbox.version=X.Y.Z`.

**IDE plugins**, installed from the built files:

| IDE | Build | Install |
|---|---|---|
| IntelliJ IDEA | `./gradlew -p ide/intellij buildPlugin` | *Settings -> Plugins -> ⚙ -> Install Plugin from Disk*, `ide/intellij/build/distributions/*.zip` |
| Eclipse | `./gradlew :glassbox-eclipse:updateSiteZip` | *Help -> Install New Software -> Add -> Archive*, `ide/eclipse/build/update-site/*.zip` |
| VS Code | `./gradlew :glassbox-jdt:shadowJar :glassbox-jdtls:bundle`, then `npm run package` in `ide/vscode` | *Extensions -> ... -> Install from VSIX*, `ide/vscode/*.vsix` |
| NetBeans | `./gradlew :glassbox-netbeans:nbm` | *Tools -> Plugins -> Downloaded -> Add Plugins*, `ide/netbeans/build/nbm/*.nbm` |

**Start an IDE with the plugin straight from Gradle**, without installing anything: each task builds the
plugin, starts the IDE with it in a sandbox of its own (your installed IDE and its settings are not touched)
and needs JDK 25 for Gradle, like the build.

IntelliJ IDEA (downloads the IDE once):

```bash
./gradlew -p ide/intellij runIde
```

Eclipse (downloads Eclipse once into the Gradle user home; workspace `~/.glassbox/sandbox/eclipse-workspace`):

```bash
./gradlew :glassbox-eclipse:runEclipse
./gradlew :glassbox-eclipse:runEclipse -Pglassbox.eclipseRelease=2026-09   # another Eclipse release
```

VS Code (needs `code` and `npm` on the PATH; installs Language Support for Java by Red Hat into the sandbox
and opens `examples/gradle-basic`):

```bash
./gradlew :glassbox-jdtls:runVsCode
./gradlew :glassbox-jdtls:runVsCode -Pglassbox.code=/path/to/code -Pglassbox.npm=/path/to/npm
```

NetBeans (downloads Apache NetBeans once into the Gradle user home):

```bash
./gradlew :glassbox-netbeans:runNetBeans
./gradlew :glassbox-netbeans:runNetBeans -Pglassbox.netbeansRelease=32   # another NetBeans release
```

Then open `examples/gradle-basic`: IntelliJ *File → Open*; Eclipse *File → Import → Gradle → Existing Gradle
Project*; NetBeans *File → Open Project*; VS Code opens it itself. The sandboxed IDE installs survive `clean`,
so the next start is fast; delete them for a fresh start: `ide/eclipse/.sandbox`, `ide/netbeans/.sandbox`,
`ide/jdtls/.sandbox` (the VS Code extensions) and their per-user data under `~/.glassbox/sandbox` (`vscode`,
`eclipse-workspace`). IntelliJ's sandbox, `ide/intellij/build/idea-sandbox`, is removed by `clean` instead,
because it lives under `build/`.

When installed from the built files, Eclipse, VS Code and NetBeans ask once whether they may add the GlassBox
agent; restart the IDE afterwards. Then open a project that uses GlassBox (one of the `examples/`) and check: no access errors
on opened members in tests, the quick fix on a private access in a test, the marks on opened members in
main code, and the reflection rewrite.

## Release

Every push to `main` that builds green is tagged and released by semantic-release; the tag publishes to
GitHub Packages and the GitHub release. Maven Central and the plugin marketplaces are published by hand,
locally. See [RELEASE.md](../RELEASE.md).
