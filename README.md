# GlassBox

![GlassBox: test private code directly](docs/images/glassbox-banner.png)

[![Maven Central](https://img.shields.io/maven-central/v/com.macstab.glassbox/glassbox-annotation)](https://central.sonatype.com/namespace/com.macstab.glassbox)

Test-only access to private members, without reflection and without changing what you ship.

```java
class PriceCalculator {
    @GlassBox("discount rules are tested in isolation")
    private BigDecimal applyDiscount(BigDecimal price) { ... }

    @GlassBox("the cache is cleared between scenarios")
    private final Map<String, BigDecimal> cache = new HashMap<>();
}

// src/test/java: plain Java, checked by javac
calculator.applyDiscount(BigDecimal.TEN);
calculator.cache.clear();
```

GlassBox copies the compiled main classes and rewrites the access flags (JVMS §4.1, §4.5, §4.6) of the
annotated elements in the copy; method code and stack map frames stay byte for byte the same. Only test
compilation and test execution see the copy; main code and the published jar keep `private`, unlike
`@VisibleForTesting`. A javac plugin checks every test access at the source line, so a rename breaks the test at
compile time, not at runtime as with `setAccessible`.
Every `@GlassBox` and `@GlassBoxFor` carries a non-blank reason; without one the build fails with `GB0112`.

| | |
|---|---|
| Dispatch | opening a private method can make a subclass method override it (javac 11+ emits `invokevirtual` for private calls, JEP 181); the build fails with `GB0301` |
| Frameworks | Spring, Jakarta, Jackson, Micronaut, Quarkus or CDI annotations on an opened element: `GB0302` |
| IDEs | IntelliJ IDEA, Eclipse, VS Code, NetBeans: no false access errors, quick fixes, reflection rewrite |
| Tested on | JDK 17, 21, 25, 27 and the newest early-access build; Gradle 8.13, 8.14.8, 9.9.3; Maven 3.9.16, 4.0.0-rc-7 |
| Minimum | Gradle 8.13 and a JDK 17 or newer toolchain for the Gradle plugin; Maven 3.9 |
| Speed | 10,000 classes in under 2 s (`TransformerPerformanceTest`); build cache and configuration cache compatible |

## Setup

Releases, the Gradle plugin included, are on Maven Central.

### Gradle (Kotlin DSL)

```kotlin
plugins {
    java
    id("com.macstab.glassbox") version "2.0.0"
}

dependencies {
    compileOnly("com.macstab.glassbox:glassbox-annotation:2.0.0")
    testImplementation("com.macstab.glassbox:glassbox-api:2.0.0")   // only for @GlassBoxFor
}
```

No `pluginManagement` entry is needed: the Gradle Plugin Portal forwards requests for artifacts it does not host
to Maven Central. A build that only reaches a company mirror adds `mavenCentral()` (or the mirror) to
`pluginManagement.repositories`.

`./gradlew build` runs `glassboxPolicy`, `glassboxClasses` (output `build/glassbox/classes/main`), the tests and
`verifyGlassBoxNoLeak`.

### Maven

```xml
<dependency>
  <groupId>com.macstab.glassbox</groupId>
  <artifactId>glassbox-annotation</artifactId>
  <version>2.0.0</version>
  <scope>provided</scope>
</dependency>
<dependency>  <!-- only for @GlassBoxFor -->
  <groupId>com.macstab.glassbox</groupId>
  <artifactId>glassbox-api</artifactId>
  <version>2.0.0</version>
  <scope>test</scope>
</dependency>

<plugin>
  <groupId>com.macstab.glassbox</groupId>
  <artifactId>glassbox-maven-plugin</artifactId>
  <version>2.0.0</version>
  <extensions>true</extensions>
  <executions>
    <execution>
      <goals>
        <goal>policy</goal>
        <goal>fingerprint</goal>
        <goal>transform</goal>
        <goal>verify</goal>
      </goals>
    </execution>
  </executions>
</plugin>
```

`<extensions>true</extensions>` is required: the extension points the output directory at the opened copy only
for `testCompile`, Surefire and Failsafe. `fingerprint` is listed above for clarity, but the extension adds it
itself, at `process-sources`, whenever a project does not bind it already.

Runnable projects in [`examples/`](examples): `gradle-basic`, `gradle-multimodule`, `gradle-jpms`,
`gradle-glassboxfor`, `maven-basic`, `maven-jpms`.

## What can be opened

| Element | Result |
|---|---|
| Top-level class (package-private) | `public` |
| Nested or inner class (any visibility) | `public`, consistently in the `InnerClasses` attribute of every class file that refers to it |
| Record, record component | type `public`; component: the backing field becomes `public` |
| Enum, its fields and methods | `public` |
| Interface, annotation type, private interface method | `public`; a private interface method becomes a `default` method |
| Field | `public`; `final` and `static` stay |
| Method, constructor | `public` |
| `@GlassBox(all = true)` on a type | the type and all declared fields, methods, constructors and direct nested types |
| `visibility = GlassBox.PACKAGE` / `PROTECTED` | opens only that far; javac enforces it in tests |
| `unseal = true` on a sealed type | tests may extend or implement it; the published class stays sealed |

Rejected at compile time: enum constructors, local and anonymous classes. Synthetic members, bridges and lambda
bodies are never touched. Opening a type does not open its implicit constructor; add `constructors = true`.
Details: [docs/semantics.md](docs/semantics.md).

## Classes you cannot annotate

```java
class PaymentClientTest {
    @GlassBoxFor(methods = "reset.*", fields = "retryCount", reason = "retry logic")
    PaymentClient client = new PaymentClient(config);      // a class from a dependency

    @Test void resetsRetries() {
        client.resetRetries();                             // private in the library
        assertThat(client.retryCount).isZero();
    }
}
```

`@GlassBoxFor` goes on a field, parameter or local variable (its declared type is opened), or on the test class
with `type = X.class` or `typeName = "..."`. The declared classes are opened in copies of their jars or class
directories that only the test suite sees. Only the declaring test class, its nested classes, lambdas and
subclasses may use an opened member; any other test class gets `GB0201`.

## Release safety

The opened classes live in a directory that is never an output of the main source set. In Gradle,
`verifyGlassBoxNoLeak` runs with `check` and before every publishing task (the Maven and Ivy publish tasks, the tasks of the `publishing` group, `publishPlugins` and `artifactoryPublish`), and
every archive task checks the file it writes; in Maven `glassbox:verify` does. They check that no class of the main
jar grants more access
than the compiler output (a relocating shade rewrite that widens nothing is fine) and scan every other produced
archive (sources, javadoc, `test-jar`, Spring Boot jar, war, assemblies) for opened classes and widened copies of
them. In Gradle a Shadow jar that replaces a disabled `jar` is not the main jar and gets the scan, not the main-jar
rule;
`failOnLeak = false` disables it with a warning (`GB0602`) on every build that builds an archive (Gradle) or runs
GlassBox (Maven). Mechanism
and threat model: [docs/release-safety.md](docs/release-safety.md).

## Configuration

```kotlin
glassbox {
    suites = listOf("test", "integrationTest")     // test suites that see opened classes
    targets { deny(".*\\.api\\..*") }               // types that must never be opened
    members { deny("(?i).*(password|secret|token).*"); denyTypes("char\\[\\]") }
    severity("GB0301", "warn")
}
```

Maven uses flat names in `<configuration>` (`<denyTargets>`, `<denyMemberNames>`). Patterns are regular
expressions matched against the whole name. Options: [docs/configuration.md](docs/configuration.md); rule ids:
[docs/rules.md](docs/rules.md).

JaCoCo data recorded on the opened classes is translated to the original classes after each test run, so every
report, aggregation and tool reads the compiler output ([docs/semantics.md](docs/semantics.md#coverage)). For JPMS blackbox test modules the test copy of
`module-info` exports every package with an opened element. IDE plugins: [GitHub
releases](https://github.com/macstab/glassbox/releases), setup and limits in [docs/ide.md](docs/ide.md).

## Limitations

- An opened private interface method becomes a `default` method; an overriding implementation or a conflicting
  default method fails the build (`GB0301`).
- Enum constructors cannot be opened (JLS §8.9: an enum class has no instances other than its constants).
- If a subclass declares a method with the same signature, opening the private method makes it an override;
  `GB0301` fails the build unless accepted with `accept`.
- Compile-time constants are inlined by javac (JLS §13.1); opening them lets tests name them, nothing more.
- Kotlin tests are not supported: kotlinc reads visibility from Kotlin metadata, not from access flags.
- Scala tests are not supported: Scala test code cannot use opened members, and a `@GlassBoxFor` in a Java file
  under a Scala source directory is ignored. The Gradle plugin warns once per project that applies the `scala` or
  `scala-base` plugin, when the build is configured: a build that reuses the configuration cache prints no warning.
- Groovy tests work in Gradle, also with `@CompileStatic`: the suite's Groovy compile task sees the opened classes.
  `@GlassBox` and `@GlassBoxFor` are read from Java sources only; a Groovy source cannot declare them. A Groovy test that mentions `@GlassBoxFor` makes
  `glassboxScan<Suite>` warn with the file name, because the declaration is ignored. A Java test in the Groovy source
  directory (compiled jointly by groovyc) has its `@GlassBoxFor` read like any other Java test, but the javac plugin
  does not run in the Groovy compile task, so its compile-time checks and [test access](docs/semantics.md#test-access)
  rules do not cover that file; put such a test under `src/<suite>/java` to have it checked.
- Quarkus: plain JUnit tests are supported. A test class annotated with `@QuarkusTest`, `@QuarkusIntegrationTest`,
  `@QuarkusMainTest` or `@QuarkusComponentTest` (also its subclasses, classes with a custom annotation meta-annotated with it, and nested classes, lambdas and anonymous classes in it) that accesses an opened member is
  not supported in 2.0.0: Quarkus loads the application classes itself and does not see the opened copies. The javac
  plugin reports the access at compile time (`GB0213`) instead of failing at runtime with `IllegalAccessError`, but
  only in the classes listed above. An access in a plain base class that a Quarkus test extends, or in a plain helper
  class a Quarkus test calls, is not detected and still fails at runtime. Keep opened-member access out of base
  classes and helpers used by Quarkus tests; put it in plain JUnit tests. A component test that is registered only through a
  `@RegisterExtension QuarkusComponentTestExtension` field, without the annotation, is not detected.
- `@GlassBoxFor` attribute values must be literals and the declared type must be written out (no `var`): the
  declarations are parsed before the tests compile. Signed jars lose their signature in the test copy (`GB0304`).

## Documentation

| | |
|---|---|
| [docs/semantics.md](docs/semantics.md) | what is opened and how |
| [docs/configuration.md](docs/configuration.md) | every Gradle and Maven option |
| [docs/rules.md](docs/rules.md) | diagnostics: id, severity, fix |
| [docs/release-safety.md](docs/release-safety.md) | release guarantees, threat model |
| [docs/ide.md](docs/ide.md) | IDE plugins: setup, troubleshooting |
| [docs/design/decisions.md](docs/design/decisions.md) | design decisions |
| [docs/design/maven-classpath.md](docs/design/maven-classpath.md) | Maven test classpath |
| [ide/vscode/README.md](ide/vscode/README.md), [ide/vscode/CHANGELOG.md](ide/vscode/CHANGELOG.md) | VS Code extension |
| [CONTRIBUTING.md](CONTRIBUTING.md), [CODE_OF_CONDUCT.md](CODE_OF_CONDUCT.md), [PR template](.github/PULL_REQUEST_TEMPLATE.md) | building, testing, contributing |
| [RELEASE.md](RELEASE.md), [CHANGELOG.md](CHANGELOG.md) | release process, releases |
| [SECURITY.md](SECURITY.md) | reporting vulnerabilities |

## Roadmap

| Release | Content |
|---|---|
| 1.0 | `@GlassBox` with `until` and `accept`, `@GlassBoxAudit`, `@GlassBoxFor` for classes of dependencies and other modules, access checks at compile time, javac plugin, Gradle and Maven plugins, leak verification, dispatch and framework analysis, JaCoCo, plugins for IntelliJ IDEA, Eclipse, VS Code and NetBeans: no false access errors, quick fixes, reflection rewrite |
| 1.0.x | marketplace publication of the IDE plugins |
| 2.0 | the reason is mandatory (`GB0112`) and the policy can require `until` (`GB0113`) and the audit data of `@GlassBoxAudit` (`requiredAudit`, `GB0108`, checked by javac and in all four IDEs); Maven 4 with the concurrent builder (Failsafe bound to `after:test` there, see [release safety](docs/release-safety.md)); Failsafe and JaCoCo (coverage of the original classes); the IDEs warn and keep the original library instead of running a test against a stale library copy (fingerprint); the leak check verifies each archive by its content; findings carry file and line |
| 2.1 | Spring proxy unwrapping (`unwrap`), `@GlassBoxFor` for generated classes of the project itself, `mutable`, `until`, `risk` and `ticket` for `@GlassBoxFor`, budgets with ratchet, PR diff report, SARIF, presets |
| 2.2 | OpenRewrite migration from reflection, candidate report, company annotations |

## License

Apache License 2.0, see [LICENSE](LICENSE).

---

Created by [Christian Schnapka](https://www.linkedin.com/in/christian-schnapka/) ([GitHub](https://github.com/nolem)) · [Macstab GmbH](https://macstab.com)
