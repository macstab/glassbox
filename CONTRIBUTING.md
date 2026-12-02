# Contributing

A change is ready when `./gradlew spotlessApply checkAll` passes and the change carries a test that fails
without it.

## Prerequisites

| Tool | Needed for |
|---|---|
| JDK 25 | running Gradle; the build toolchain (`glassbox.java-conventions`) is 25 |
| JDK 17, 21, 27 | test toolchains (`glassbox.testJdks=25,17,21,27` in `gradle.properties`), provisioned by the foojay resolver in `settings.gradle.kts` |
| early-access JDK (optional) | `testJdkEa`: `export GLASSBOX_JDK_EA="$(scripts/fetch-ea-jdk.sh)"` or `-Pglassbox.jdkEa=<JAVA_HOME>` |
| Node.js, npm | `ide/vscode` (`npm test`, `npm run package`), `vscodeTest`, `:glassbox-jdtls:jdtlsIntegrationTest` |
| `code` on the PATH | `:glassbox-jdtls:runVsCode` |

Docker is not needed. The build downloads what it tests against: Eclipse and NetBeans once into the Gradle
user home (`caches/glassbox-ides`), the Java language server into `ide/jdtls/build/jdtls`, IntelliJ IDEA
through the IntelliJ Platform Gradle plugin.

## Commands

```bash
./gradlew spotlessApply      # google-java-format, import order, license header
./gradlew unitTests          # stage 1: compile, javadoc and unit tests of every module on JDK 25
./gradlew check              # stage 1, then stage 2 (table below) in parallel
./gradlew coverageReport     # build/reports/coverage/html
./gradlew coverageCheck      # coverageReport, then fail below a package floor
./gradlew checkAll           # every module's check, coverageCheck, intellijTest, vscodeTest
./gradlew performanceTest    # wall-clock benchmarks; alone, on an idle machine

./gradlew -p ide/intellij test                                       # IntelliJ plugin (separate build)
./gradlew :glassbox-eclipse:eclipseIntegrationTest                   # headless Eclipse (also in check)
./gradlew :glassbox-netbeans:netbeansIntegrationTest                 # real NetBeans, opens a window
./gradlew :glassbox-jdtls:jdtlsIntegrationTest -Pglassbox.node=/path/to/node   # VS Code actions over LSP
```

`spotlessCheck` runs before any test task (`mustRunAfter`). Every stage 2 task depends on `:unitTests`, so
the matrix starts only after stage 1 passed; each Maven variant has its own build directory and each
TestKit cell its own project directory, so they run concurrently.

| Stage 2 part | Task |
|---|---|
| unit tests on JDK 17, 21, 27, EA | `testJdk17`, `testJdk21`, `testJdk27`, `testJdkEa` in every library module |
| TestKit and compatibility matrix: Gradle 8.13, 8.14.8 and the wrapper version x toolchains 17, 21, 25, 27, EA x configuration cache on/off; golden test of `examples/gradle-*` | `:glassbox-gradle-plugin:functionalTest` |
| Maven invoker tests, Maven 3 and 4 x JDK 17, 21, 25, 27, EA | `:glassbox-maven-plugin:mavenIt<3\|4>Jdk<n>` |
| golden test of `examples/maven-*` | `:glassbox-maven-plugin:mavenExamples` |
| headless Eclipse with plugin and agent on a real workspace | `:glassbox-eclipse:eclipseIntegrationTest` |

`netbeansIntegrationTest` and `jdtlsIntegrationTest` are not in `check`. The NetBeans test starts NetBeans
with the module and the javac agent; a probe module (`ide/netbeans/src/e2e`) compiles test classes through
`JavaSource` with nb-javac in NetBeans' module class loader, and the task checks the errors and
`messages.log`. `NbJavacAgentTest` covers nb-javac without the IDE in the unit tests. `jdtlsIntegrationTest`
drives the extension's code actions against the real Eclipse JDT language server with the agent.

Matrix properties: `-Pglassbox.gradleVersions=8.13,9.9.3`, `-Pglassbox.mavenJdks=17,25`,
`-Pglassbox.maven4Version=...`, `-Pglassbox.requireEaJdk=true` (CI; fails if no EA JDK is configured).
`vscodeTest` takes `-Pglassbox.npm=` when npm is not on the daemon's PATH.

CI (`.github/workflows/build.yml`) runs stage 1 on Ubuntu and Windows, then one job per stage 2 part with
`-x :unitTests`; NetBeans runs on Linux only, under `xvfb-run`.

## Trying a build

Into `~/.m2`, unsigned and unreleased:

```bash
./gradlew publishToMavenLocal
./mvnw -f glassbox-maven-plugin/pom.xml install -Drevision=X.Y.Z -DskipTests -Dinvoker.skip=true
```

A Gradle consumer adds `mavenLocal()` to `pluginManagement.repositories` and `repositories`, then
`id("com.macstab.glassbox") version "X.Y.Z"`. `./gradlew -p examples/gradle-basic build` needs neither: it
uses this repository through a composite build. Maven: `./mvnw -f examples/maven-basic/pom.xml verify
-Dglassbox.version=X.Y.Z`.

Each IDE starts from Gradle with the plugin in a sandbox of its own; the installed IDE and its settings are
not touched:

```bash
./gradlew -p ide/intellij runIde        # -Pglassbox.ideaHome=<IntelliJ IDEA.app> uses a local IDE
./gradlew :glassbox-eclipse:runEclipse   # -Pglassbox.eclipseRelease=2026-09 (default)
./gradlew :glassbox-jdtls:runVsCode      # -Pglassbox.code=... -Pglassbox.npm=...; opens examples/gradle-basic
./gradlew :glassbox-netbeans:runNetBeans # -Pglassbox.netbeansRelease=32 (default)
```

Sandboxes survive `clean`: `ide/eclipse/.sandbox`, `ide/netbeans/.sandbox`, `ide/jdtls/.sandbox`, plus
`~/.glassbox/sandbox/{eclipse-workspace,vscode}`. Delete them for a fresh start. IntelliJ's
`ide/intellij/build/idea-sandbox` is removed by `clean`.

Installable files:

| IDE | Build | Install from |
|---|---|---|
| IntelliJ IDEA | `./gradlew -p ide/intellij buildPlugin` | `ide/intellij/build/distributions/*.zip`, *Install Plugin from Disk* |
| Eclipse | `./gradlew :glassbox-eclipse:updateSiteZip` | `ide/eclipse/build/update-site/*.zip`, *Install New Software -> Archive* |
| VS Code | `./gradlew :glassbox-jdt:shadowJar :glassbox-jdtls:bundle`, then `npm run package` in `ide/vscode` | `ide/vscode/*.vsix`, *Install from VSIX* |
| NetBeans | `./gradlew :glassbox-netbeans:nbm` | `ide/netbeans/build/nbm/*.nbm`, *Plugins -> Downloaded* |

Installed from files, Eclipse, VS Code and NetBeans ask once to add the GlassBox agent; restart afterwards.

## Modules

| Gradle project (directory) | Content |
|---|---|
| `glassbox-annotation` | `@GlassBox`, `@GlassBoxAudit` |
| `glassbox-api` | `@GlassBoxFor` and its enums, for test code |
| `glassbox-rules` | neutral element model, `RuleId`, policy and rule engine, shared by every adapter |
| `glassbox-core` | ASM transformer, dispatch and framework analysis, leak verifier |
| `glassbox-javac` | javac plugin |
| `glassbox-gradle-plugin` | Gradle plugin, shaded, ASM relocated to `com.macstab.glassbox.shaded.asm` |
| `glassbox-maven-plugin` | Maven plugin; Gradle drives the Maven wrapper build (descriptor and invoker tests are Maven-native) |
| `glassbox-jdt` (`ide/jdt`) | Java agent weaving ECJ's visibility checks, for Eclipse and VS Code |
| `glassbox-jdt-fixes` (`ide/jdt-fixes`) | quick fixes, completion and reflection rewrite on the Eclipse DOM; used by Eclipse, VS Code and NetBeans |
| `glassbox-eclipse` (`ide/eclipse`) | Eclipse OSGi bundle, feature and p2 update site; agent setup in `eclipse.ini` |
| `glassbox-jdtls` (`ide/jdtls`) | Java language server bundle providing the VS Code code actions |
| `glassbox-agent-core` (`ide/agent-core`) | compiler-independent agent logic: policy caching, reflective lookups, access decisions |
| `glassbox-javac-agent` (`ide/javac-agent`) | Java agent weaving javac's `Resolve` and `Log`, for nb-javac and other javac-based editors |
| `glassbox-netbeans` (`ide/netbeans`) | NetBeans module (NBM), hints, agent setup in `netbeans.conf` |

Outside `settings.gradle.kts`: `ide/intellij` (its own Gradle build, its own `Openers`, no agent: the
platform has an extension point for the access decision), `ide/vscode` (npm), `ide/golden` (declaration and
reflection fixtures read by the javac, jdt-fixes and IntelliJ tests), `build-logic` (convention plugins
`glassbox.java-conventions`, `.shadow`, `.publishing`, `.maven-build`), `examples` (standalone builds, also
the golden release tests), `scripts`.

## Code rules

- Bytecode: `options.release = 17` from `glassbox.java-conventions`. `ide/eclipse`, `ide/jdtls`,
  `ide/jdt-fixes`, `ide/netbeans` and `ide/intellij` override it to 21. The compiler agents (`ide/jdt`,
  `ide/javac-agent`, `ide/agent-core`) stay at 17: they load into whatever JDK the IDE's compiler runs on.
- `compileJava` runs with `-Xlint:all,-processing,-serial -Werror`.
- Formatting: Spotless with google-java-format, import order `java, javax, org, com, static`, unused imports
  removed. Every `.java` file starts with
  `/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */` (Spotless
  `licenseHeader` writes it).
- Javadoc on every public type and member: `javadoc` runs with `-Xdoclint:all -Werror` and is part of
  `unitTests`, so a missing or malformed comment fails stage 1, not first the release.
- Nullness: [JSpecify](https://jspecify.dev) annotations, `compileOnly`. No checker (NullAway or similar)
  is wired in. No Lombok.
- Error messages name the class, the member and the reason.
- Coverage: `coverageCheck` fails when a package's line or branch coverage drops below its entry in
  `packageCoverageFloors` (root `build.gradle.kts`). A floor is the value `coverageReport` measured when it
  was set, rounded down to the next 5%. Raise it by the same rule, only after `coverageReport` shows the
  higher value; `null` as branch floor means the package has no branches.

## Where a change goes

A new rule id is a constant in `com.macstab.glassbox.rules.RuleId`, in its group (`GB01xx` declarations,
`GB02xx` test access, `GB03xx` transformation, `GB04xx` proxies, `GB05xx` usage, expiry and budgets,
`GB06xx` release safety), plus its entry in [docs/rules.md](docs/rules.md): id, default severity, meaning,
fix. Ids are public contract and never reused.

Quick fixes and the reflection rewrite live in `ide/jdt-fixes` for Eclipse, VS Code and NetBeans, and in
`ide/intellij` (`Openers`) for IntelliJ. A behavioural change usually touches both plus `ide/golden`. A new
IDE feature also updates the capability table in [docs/ide.md](docs/ide.md).

## Commits and branches

Messages follow [Conventional Commits](https://www.conventionalcommits.org), `type(scope): subject`, with
`!` or a `BREAKING CHANGE:` footer for an incompatible change. semantic-release derives the version and
`CHANGELOG.md` from them on `main` ([RELEASE.md](RELEASE.md)); a non-conforming message contributes nothing.

Every commit carries `Signed-off-by:` (`git commit -s`), certifying the
[Developer Certificate of Origin](https://developercertificate.org). The `DCO (Signed-off-by)` job in
`build.yml` checks every non-merge commit of a pull request and fails on a missing trailer.

`develop` is the default branch. Branch from it (`feat/...`, `fix/...`) and open the pull request against
it; the branch builds once per commit through that pull request. `main` receives `develop` for a release
only.

## Pull request checklist

- [ ] Branched from and targeting `develop`.
- [ ] `./gradlew spotlessApply checkAll` passes.
- [ ] Every fix or feature has a test that fails without it.
- [ ] `coverageCheck` passes, or a floor was raised with the `coverageReport` value.
- [ ] Conventional Commit messages, each with `Signed-off-by:`.
- [ ] [docs/rules.md](docs/rules.md), [docs/ide.md](docs/ide.md), [docs/configuration.md](docs/configuration.md)
  or [docs/semantics.md](docs/semantics.md) updated in the same pull request where behaviour changed.
- [ ] One logical change.

## Licensing

GlassBox is Apache-2.0 ([LICENSE](LICENSE), [NOTICE](NOTICE)); bundled third-party code and its licenses are
listed per distribution in [THIRD-PARTY-NOTICES](THIRD-PARTY-NOTICES).
Contributions are accepted under Apache-2.0, inbound = outbound, with the DCO sign-off above.

## Bug reports

Use the bug report issue template: GlassBox version, build tool and version, JDK, IDE and version if an IDE
is involved, a reproduction, expected and actual behaviour, relevant log or build output. Vulnerabilities
go through [SECURITY.md](SECURITY.md), never a public issue.
