# Developing GlassBox

## Requirements

- JDK 25 to run the build; JDK 17, 21 and 27 are provisioned through Gradle toolchains.
- Optional: the newest early-access JDK, `export GLASSBOX_JDK_EA="$(scripts/fetch-ea-jdk.sh)"`.

## Build

```bash
./gradlew check            # everything except the benchmark
./gradlew performanceTest  # on an otherwise idle machine
```

`check` runs:

| Part | Where |
|---|---|
| Unit tests on JDK 25, 17, 21, 27 and the early-access JDK | every library module (`test`, `testJdk17`, `testJdk21`, `testJdk27`, `testJdkEa`) |
| Gradle TestKit tests and the compatibility matrix (Gradle 8.13, 8.14, 9.x × toolchains 17, 21, 25, 27, EA × configuration cache on and off) | `:glassbox-gradle-plugin:functionalTest` |
| Golden release test of the Gradle examples | `:glassbox-gradle-plugin:functionalTest` |
| Maven invoker integration tests on Maven 3.9 and Maven 4 × JDK 17, 21, 25, 27, EA | `:glassbox-maven-plugin:mavenIt*` |
| Golden release test of the Maven examples | `:glassbox-maven-plugin:mavenExamples` |
| Headless Eclipse with the plugin and the agent on a real workspace | `:glassbox-eclipse:eclipseIntegrationTest` |
| javac with and without the javac agent on JDK 17, 21, 25, 27 | `:glassbox-javac-agent:test*` |
| NetBeans hints and fixes with NetBeans' own hint test API | `:glassbox-netbeans:test` |

Not in `check`, because it needs Node.js and downloads the Java language server (CI runs it in the VS Code
job): `./gradlew :glassbox-jdtls:jdtlsIntegrationTest` drives the code actions of the VS Code extension over LSP
against the real Eclipse JDT language server with the agent (`-Pglassbox.node=/path/to/node` if `node` is not on
the PATH of the Gradle daemon).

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

- Java 17 bytecode (`--release 17`), JSpecify nullness annotations, no Lombok.
- `-Xlint:all -Werror` for main code, `-Xdoclint:all -Werror` for Javadoc, google-java-format through Spotless
  (`./gradlew spotlessApply`).
- Error messages name the class, the member and the reason.

## Release

Releases are automatic: every push to `main` that builds green is released by semantic-release and
signed with the Macstab release key. See [RELEASE.md](../RELEASE.md).
