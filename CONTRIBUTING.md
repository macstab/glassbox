# Contributing

A change is ready when `./gradlew spotlessApply checkAll` passes and every change carries its own
test. This file says how to get there, where each kind of change goes, and what a pull request has
to show.

## Prerequisites

| Tool | Needed for |
|---|---|
| JDK 25 | running Gradle and the build itself; JDK 17, 21 and 27 are provisioned through Gradle toolchains and need nothing installed |
| Node.js and npm | `ide/vscode` (`npm test`, `npm run package`) and `:glassbox-jdtls:jdtlsIntegrationTest` |
| `code` on the PATH | `:glassbox-jdtls:runVsCode` |
| Nothing else | Docker is not needed; Gradle downloads Eclipse, NetBeans and the Java language server itself, into the Gradle user home |

Details, including the optional early-access JDK, are in [docs/development.md](docs/development.md).

## Everyday commands

```bash
./gradlew spotlessApply          # formats every module to the repository style
./gradlew unitTests               # stage 1: compile and every module's unit tests, default JDK
./gradlew check                   # stage 1, then the matrix (other JDKs, Gradle/Maven variants) in parallel
./gradlew checkAll                # check, the coverage gate, the IntelliJ plugin and the VS Code extension
./gradlew coverageReport          # build/reports/coverage/html
./gradlew coverageCheck           # coverageReport, then fails on a regression below a package's floor
```

`checkAll` runs the VS Code extension's tests through npm; `-Pglassbox.npm=` and `-Pglassbox.node=`
name npm and node if the Gradle daemon does not find them on its PATH.

IDE-specific tasks, not part of `check` because they need Node.js or download an IDE
([docs/development.md](docs/development.md) has the full list and properties such as
`-Pglassbox.node=`):

```bash
./gradlew :glassbox-eclipse:eclipseIntegrationTest
./gradlew :glassbox-netbeans:netbeansIntegrationTest
./gradlew :glassbox-jdtls:jdtlsIntegrationTest -Pglassbox.node=/path/to/node
./gradlew -p ide/intellij test                 # IntelliJ plugin, a build of its own
```

Try the plugin in a real IDE, started from Gradle, without installing anything:

```bash
./gradlew -p ide/intellij runIde
./gradlew :glassbox-eclipse:runEclipse
./gradlew :glassbox-jdtls:runVsCode
./gradlew :glassbox-netbeans:runNetBeans
```

## Repository layout

| Path | Content |
|---|---|
| `glassbox-annotation` | `@GlassBox`, `@GlassBoxAudit` |
| `glassbox-api` | `@GlassBoxFor` and its enums, for test code |
| `glassbox-rules` | neutral element model, rule ids, policy and the rule engine, shared by all adapters |
| `glassbox-core` | ASM transformer, dispatch and framework analysis, leak verifier |
| `glassbox-javac` | javac plugin |
| `glassbox-gradle-plugin` | Gradle plugin, shaded with relocated ASM |
| `glassbox-maven-plugin` | Maven plugin, built with the Maven wrapper (descriptor and invoker tests are Maven-native) |
| `ide/jdt` (`glassbox-jdt`) | Java agent weaving the Eclipse compiler's (ECJ) visibility checks; shared by Eclipse and VS Code |
| `ide/jdt-fixes` (`glassbox-jdt-fixes`) | quick fixes and the reflection rewrite on the Eclipse DOM, shared by Eclipse and VS Code |
| `ide/eclipse` (`glassbox-eclipse`) | Eclipse plugin (OSGi bundle) and its agent setup in `eclipse.ini` |
| `ide/jdtls` (`glassbox-jdtls`) | bundle of the Java language server providing the VS Code extension's code actions |
| `ide/vscode` | the VS Code extension itself (`npm`-built; not a Gradle module) |
| `ide/agent-core` (`glassbox-agent-core`) | compiler-independent logic shared by the Eclipse and javac agents: policy caching, reflective lookups, the shape of access decisions |
| `ide/javac-agent` (`glassbox-javac-agent`) | Java agent weaving javac's `Resolve` and `Log`, for NetBeans (nb-javac) and other javac-based editors |
| `ide/netbeans` (`glassbox-netbeans`) | NetBeans plugin and its agent setup in `netbeans.conf` |
| `ide/intellij` | IntelliJ IDEA plugin, a build of its own (its own Openers, no agent: it has a native extension point for the access decision) |
| `ide/golden` | fixture pairs (declaration problems, reflection rewrites) shared by every IDE's tests |
| `build-logic` | convention plugins (`glassbox.java-conventions`, `.shadow`, `.publishing`, `.maven-build`) |
| `examples` | standalone example builds, also used by the golden release tests |
| `docs` | reference documentation |
| `scripts` | maintenance scripts (`fetch-ea-jdk.sh`) |

## Code rules

- **Bytecode target.** `--release 17` for the library modules; the IDE modules that need newer APIs
  (`ide/eclipse`, `ide/jdtls`, `ide/netbeans`, `ide/jdt-fixes`) build at `--release 21`. The agents that
  run inside a compiler (`ide/jdt`, `ide/javac-agent`, `ide/agent-core`) stay at 17, since they must load
  in whatever JDK the IDE or its compiler runs on. Check `build-logic/src/main/kotlin/glassbox.java-conventions.gradle.kts`
  and a module's own `build.gradle.kts` before assuming either.
- **Nullness.** [JSpecify](https://jspecify.dev) (`@Nullable` and friends), `compileOnly`; there is no
  NullAway or other static nullness checker wired into the build.
- **Formatting.** google-java-format through Spotless, import order `java, javax, org, com, (static)`,
  no unused imports, enforced by `spotlessCheck` before any test runs. `./gradlew spotlessApply` fixes it.
- **License header.** Every `.java` file starts with
  `/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */`; Spotless'
  `licenseHeader` adds it for you.
- **Javadoc.** Every public type and member; `-Xdoclint:all -Werror` fails the build on a missing or
  malformed one.
- **Tests.** Every fix comes with a test that fails without it; every new behaviour with a test that
  proves it. `./gradlew coverageCheck` additionally fails if a package's line or branch coverage drops
  below the floor in `packageCoverageFloors` (root `build.gradle.kts`): each floor is the coverage
  measured when it was set, rounded down to the next 5%. Raise a floor only after `coverageReport` shows
  the package really covers more, by the same rounding.

## Typical changes

**Add a rule id.** Add the constant to `RuleId` in `glassbox-rules` (`com.macstab.glassbox.rules.RuleId`,
`GB01xx` declarations, `GB02xx` test access, `GB03xx` transformation, `GB06xx` release safety — pick the
existing group the rule belongs to), then document it in [docs/rules.md](docs/rules.md): id, default
severity, meaning, fix. Ids are part of the public contract and are never reused for another meaning.

**Change what an IDE's quick fix or reflection rewrite does.** Eclipse and VS Code share one engine,
`ide/jdt-fixes` (operates on the Eclipse DOM); NetBeans and IntelliJ each have their own `Openers`
(`ide/netbeans`, `ide/intellij`). A behavioural change to the fixes or the rewrite usually touches two
of these three places, plus the shared fixtures in `ide/golden` that all four IDEs' tests read.

**Add an IDE feature.** It touches, as relevant: `ide/intellij` (its own plugin APIs), `ide/jdt-fixes`
plus `ide/eclipse` (Eclipse-specific wiring) for Eclipse, `ide/jdt-fixes` plus `ide/jdtls` and
`ide/vscode` for VS Code, `ide/netbeans`'s own hints for NetBeans. Update the capability table in
[docs/ide.md](docs/ide.md) in the same change.

## Commits

Commit messages follow [Conventional Commits](https://www.conventionalcommits.org):
`type(scope): subject`. semantic-release reads them from `main` to pick the next version and to write
`CHANGELOG.md` ([RELEASE.md](RELEASE.md#commit-message-format-conventional-commits),
[`.github/workflows/semantic-release.yml`](.github/workflows/semantic-release.yml)); an unconventional
message on `main` contributes nothing to either. Mark an incompatible change with `!` after the type or
a `BREAKING CHANGE:` footer.

Every commit needs a `Signed-off-by:` trailer — `git commit -s` — certifying the
[Developer Certificate of Origin](https://developercertificate.org): that you wrote the change or
otherwise have the right to submit it under this project's license. A commit without one is not
accepted.

## Branches

Branch from `develop` (`feat/...`, `fix/...`) and open a pull request into `develop`. `develop` is only
built and tested, never released. A release is `develop` merged into `main`; every push to `main` that
builds green is released by semantic-release ([RELEASE.md](RELEASE.md)). Releasing is not part of a
regular contribution: you will not need to touch `main`.

## Pull request checklist

- [ ] Branched from `develop`, targeting `develop`.
- [ ] `./gradlew spotlessApply checkAll` passes locally (narrower commands from
  [Everyday commands](#everyday-commands) while iterating).
- [ ] Every fix or feature has a test that fails without the change.
- [ ] Coverage did not drop below a package's floor (`./gradlew coverageCheck`), or the floor was raised
  with evidence.
- [ ] Commit messages are Conventional Commits; each carries `Signed-off-by:`.
- [ ] Documentation that describes the changed behaviour is updated in the same pull request
  ([docs/rules.md](docs/rules.md), [docs/ide.md](docs/ide.md), [docs/configuration.md](docs/configuration.md),
  [docs/semantics.md](docs/semantics.md), as relevant).
- [ ] One logical change per pull request.

## Licensing

Contributions are accepted under this project's license, Apache-2.0. By opening a pull request you
agree that your contribution is licensed under Apache-2.0 and that submitting it does not grant or
imply any other license (inbound = outbound). See [Commits](#commits) for the DCO sign-off this
requires on every commit.

## Reporting a bug

Open an issue with the bug report template: the GlassBox version, your build tool and its version, the
JDK, the IDE and its version if the problem involves an IDE integration, a reproduction, what you
expected, what happened, and any relevant log or build output. Found a security vulnerability instead?
See [SECURITY.md](SECURITY.md) — do not open a public issue for it.
