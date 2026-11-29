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
| `ide/intellij` | IntelliJ IDEA plugin, a build of its own: `./gradlew -p ide/intellij test buildPlugin` (`-Pglassbox.ideaHome=<IntelliJ IDEA.app>` uses a local IDE instead of downloading it) |
| `ide/vscode` | VS Code extension: `npm test`, `npm run package` (after `./gradlew :glassbox-jdt:shadowJar`) |
| `build-logic` | convention plugins |
| `examples` | standalone example builds |

## Conventions

- Java 17 bytecode (`--release 17`), JSpecify nullness annotations, no Lombok.
- `-Xlint:all -Werror` for main code, `-Xdoclint:all -Werror` for Javadoc, google-java-format through Spotless
  (`./gradlew spotlessApply`).
- Error messages name the class, the member and the reason.

## Release

1. Set the version in `gradle.properties`, `glassbox-maven-plugin/pom.xml`, `ide/intellij/build.gradle.kts`,
   `ide/vscode/package.json` and the examples; date the entry in `CHANGELOG.md`.
2. Run everything:

   ```bash
   ./gradlew check :glassbox-jdt:shadowJar
   ./gradlew -p ide/intellij test buildPlugin verifyPluginProjectConfiguration
   (cd ide/vscode && npm test && npm run package)
   ```
3. Tag `v<version>` and publish. The build prepares the artifacts; uploads need credentials and are never run by
   the build. Not set up yet: signing, the Maven Central Portal upload and the Gradle `plugin-publish` plugin.

| Artifact | Target |
|---|---|
| `glassbox-annotation`, `-api`, `-rules`, `-core`, `-javac` | Maven Central; POMs and publications are prepared (`publishToMavenLocal` works today) |
| `glassbox-maven-plugin` | Maven Central (`./mvnw -f glassbox-maven-plugin deploy` once a distribution repository is configured) |
| `glassbox-gradle-plugin` | Gradle Plugin Portal (needs `com.gradle.plugin-publish`) |
| IntelliJ plugin (`ide/intellij/build/distributions/*.zip`) | JetBrains Marketplace (`publishPlugin` with a token) |
| VS Code extension (`ide/vscode/*.vsix`) | Visual Studio Marketplace and Open VSX (`vsce publish`, `ovsx publish`) |
| JDT agent (`ide/jdt/build/libs/glassbox-jdt-<version>.jar`) | GitHub release asset |
