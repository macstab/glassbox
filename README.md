# GlassBox

![GlassBox: test private code directly](docs/images/glassbox-banner.png)

[![Maven Central](https://img.shields.io/maven-central/v/com.macstab.glassbox/glassbox-annotation)](https://central.sonatype.com/namespace/com.macstab.glassbox)

**Test-only access to private members. No reflection. Nothing changes in what you ship.**

```java
class PriceCalculator {
    @GlassBox("discount rules are tested in isolation")
    private BigDecimal applyDiscount(BigDecimal price) { ... }

    @GlassBox
    private final Map<String, BigDecimal> cache = new HashMap<>();
}

// src/test/java – plain Java, checked by the compiler
calculator.applyDiscount(BigDecimal.TEN);
calculator.cache.clear();
```

Complete tests often need private state, private helpers and private constructors. Today that means
`setAccessible`, member names as strings and failures that only show up at runtime after a rename. GlassBox
opens exactly the annotated elements for **test compilation and test execution**, so tests use them like any
other member: type-safe, refactoring-safe and checked by `javac`.

- **Release-safe by construction.** The opened classes live in a separate directory that is never an output of
  the main source set. Every build proves it: the main jar is checked byte for byte against the compiler output,
  and every other published artifact (sources, javadoc, Spring Boot jars, `test-jar`, war, assemblies) is checked
  for opened classes and widened access flags. See [docs/release-safety.md](docs/release-safety.md).
- **Also for classes you cannot annotate.** `@GlassBoxFor` in test code opens members of dependencies and of
  other modules of the build, only for the test classes that declare it.
- **Correct.** Opening a method can change virtual dispatch (since Java 11 even `this.m()` compiles to
  `invokevirtual`). GlassBox detects every such case across your code and fails the build.
- **Compile-time feedback.** A javac plugin reports invalid declarations and every access a test is not allowed to
  make at the source line.
- **Gradle and Maven.** Built and tested against Gradle 8.13, 8.14.x and the current 9 release; Maven 3.9 and
  Maven 4. Java 17, 21, 25, the latest release and early-access builds.
- **Fast.** 10,000 classes in under 2 seconds (`TransformerPerformanceTest`); Gradle build cache and
  configuration cache compatible.

## Why GlassBox

**Private means: not for callers. It does not mean: not for tests.**

- **Real coverage needs direct access.** The edge cases of a private method are often reachable through the
  public API only with absurd setups, or not at all. The coverage number then looks fine while the critical
  branches stay unchecked.
- **Clean spies and mocks.** Without stubbing or verifying internal steps, tests exercise whole chains at once;
  when one fails, nobody knows which part is wrong.
- **Encapsulation stays.** Every caller still sees `private`. Only the tests get access, explicitly, per element
  and per test class, and nothing of it is shipped.
- **Refactoring is safe.** A renamed private method breaks the test at compile time, at the right line, instead
  of failing silently at runtime as reflection does.

> See the [changelog](CHANGELOG.md) for the current release and the [roadmap](#roadmap).

## Contents

- [Why GlassBox](#why-glassbox)
- [Setup in 30 seconds](#setup-in-30-seconds)
- [What can be opened](#what-can-be-opened)
- [Classes you cannot annotate](#classes-you-cannot-annotate)
- [Release safety](#release-safety)
- [Configuration](#configuration)
- [JaCoCo, JPMS, IDEs](#jacoco-jpms-ides)
- [Limitations](#limitations)
- [FAQ](#faq)
- [Documentation](#documentation)
- [Roadmap](#roadmap)
- [License](#license)

## Setup in 30 seconds

`X.Y.Z` is the [latest release](https://github.com/macstab/glassbox/releases), shown in the badge above. Releases are
published to Maven Central, the Gradle plugin included.

### Gradle (Kotlin DSL)

```kotlin
// settings.gradle.kts: the plugin comes from Maven Central
pluginManagement {
    repositories {
        gradlePluginPortal()
        mavenCentral()
    }
}
```

```kotlin
plugins {
    java
    id("com.macstab.glassbox") version "X.Y.Z"
}

dependencies {
    compileOnly("com.macstab.glassbox:glassbox-annotation:X.Y.Z")
    testImplementation("com.macstab.glassbox:glassbox-api:X.Y.Z")   // only for @GlassBoxFor
}
```

That is all. `./gradlew build` compiles your code, opens the annotated elements in
`build/glassbox/classes/main`, runs the tests against them and verifies the jars.

### Maven

```xml
<dependency>
  <groupId>com.macstab.glassbox</groupId>
  <artifactId>glassbox-annotation</artifactId>
  <version>X.Y.Z</version>
  <scope>provided</scope>
</dependency>

<dependency>  <!-- only for @GlassBoxFor -->
  <groupId>com.macstab.glassbox</groupId>
  <artifactId>glassbox-api</artifactId>
  <version>X.Y.Z</version>
  <scope>test</scope>
</dependency>

<plugin>
  <groupId>com.macstab.glassbox</groupId>
  <artifactId>glassbox-maven-plugin</artifactId>
  <version>X.Y.Z</version>
  <extensions>true</extensions>
  <executions>
    <execution>
      <goals>
        <goal>policy</goal>
        <goal>transform</goal>
        <goal>verify</goal>
      </goals>
    </execution>
  </executions>
</plugin>
```

`<extensions>true</extensions>` is required: the extension shows the opened classes to test compilation,
Surefire, Failsafe and JaCoCo, and to nothing else.

Runnable examples: [`examples/`](examples) (Gradle basic, multi-module, JPMS and `@GlassBoxFor`; Maven basic and
JPMS).

## What can be opened

| Element | Result |
|---|---|
| Top-level class (package-private) | `public` |
| Nested or inner class (any visibility) | `public`, consistently in every class file that refers to it |
| Record, record component | type `public`; component: the backing field becomes `public` |
| Enum, its fields and methods | `public` |
| Field | `public`; `final` and `static` stay |
| Method, constructor | `public` |
| `@GlassBox(all = true)` on a type | the type and all declared fields, methods, constructors and direct nested types |
| `visibility = GlassBox.PACKAGE` / `PROTECTED` | opens only that far; javac enforces it for your tests |

Rejected at compile time: enum constructors, local and anonymous classes. Synthetic members, bridges and lambda bodies are never touched; `module-info` only gains exports in the test copy. Opening a type does not
open its implicit constructor; add `constructors = true`.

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

`@GlassBoxFor` goes on a field, parameter or local variable (its type is opened), or on the test class with
`type = X.class` or `typeName = "…"`. GlassBox opens the declared classes in copies of their jars or class
directories, which only the test suite sees; the original jars stay untouched.

All test classes of a suite share one copy, so it holds the union of all declarations. Which test may use what
is checked while the tests compile: only the declaring class, its nested classes, lambdas and subclasses may use
an opened member; any other test class gets `GB0201` at the source line. Details:
[docs/semantics.md](docs/semantics.md#classes-you-cannot-annotate-glassboxfor).

## Release safety

| Guarantee | How it is enforced |
|---|---|
| The main jar contains the compiler output byte for byte | `verifyGlassBoxNoLeak` (Gradle) / `glassbox:verify` (Maven) on every build |
| No opened class in any produced archive (jar, sources, `test-jar`, Spring Boot jar, war, assemblies) | same task; also detects repackaged copies with widened flags |
| Only test compilation and test execution see the opened classes | Gradle: only the configured suites are rewired. Maven: the output directory is switched only for the duration of `testCompile`, Surefire, Failsafe and JaCoCo |
| Other modules of a multi-module build never see opened classes | tested for Gradle and Maven reactors |
| Same artifacts with and without GlassBox | golden release test over all examples |

Disabling the verification requires `failOnLeak = false` and logs a warning on every build.

## Configuration

```kotlin
glassbox {
    suites = listOf("test", "integrationTest")     // which test suites see opened classes
    targets { deny(".*\\.api\\..*") }               // types that must never be opened
    members { deny("(?i).*(password|secret|token).*"); denyTypes("char\\[\\]") }
    severity("GB0301", "warn")                      // rule ids: docs/rules.md
}
```

Maven has the same options in `<configuration>`, under different names where Gradle nests them in a block (for
example `targets { deny(...) }` is `<denyTargets>`, `members { deny(...) }` is `<denyMemberNames>`). All patterns
are regular expressions that must match the whole name. Reference: [docs/configuration.md](docs/configuration.md).

## JaCoCo, JPMS, IDEs

- **JaCoCo:** coverage is recorded against the opened bytes; GlassBox points the report and verification tasks
  (Gradle) and goals (Maven) at them. Line coverage is proven identical to a build without GlassBox.
- **JPMS:** whitebox tests work on the class path (Gradle's default) and patched into the module (Maven
  Surefire's default). For blackbox test modules the test copy of `module-info` exports every package with an
  opened element; the published descriptor stays unchanged.
- **IDEs:** plugins for IntelliJ IDEA, Eclipse, VS Code and NetBeans remove the access errors in test code exactly
  where the build allows the access (Eclipse, VS Code and NetBeans: with the limits listed in
  [docs/ide.md](docs/ide.md#limits-of-the-agents-eclipse-vs-code-netbeans)), offer quick fixes that open a member
  with `@GlassBox` or `@GlassBoxFor`, and rewrite reflection in tests (`ReflectionTestUtils`, `Whitebox`,
  `FieldUtils`, `getDeclaredField` …) into plain Java. Delegate test runs to Gradle or Maven. Get the plugin for
  your IDE from the [GitHub release](https://github.com/macstab/glassbox/releases) once published, or build it
  from source; see [docs/ide.md](docs/ide.md).

## Limitations

- **Private interface methods** become `default` methods when opened; GlassBox fails the build (`GB0301`) if an
  implementing class would override them or a second default method would conflict.
- **Enum constructors** cannot be opened; the JVM forbids instantiating enums.
- **Dispatch:** if a subclass declares a method with the same signature, opening the private method makes the
  subclass override it. GlassBox fails the build (`GB0301`) unless you accept it explicitly.
- **Framework annotations** (Spring, JPA, Jackson, CDI, …) on an opened element fail the build (`GB0302`):
  proxies intercept public methods, serializers pick up public fields.
- **Compile-time constants** are inlined by javac; opening them lets tests name them, nothing more.
- **Kotlin tests** are not supported: kotlinc reads visibility from Kotlin metadata, not from access flags.
- **`@GlassBoxFor` attribute values must be literals**, and the declared type must be written out (no `var`): the
  declarations are read before the tests compile. Signed jars lose their signature in the test copy (`GB0304`).

## FAQ

**Why not `@VisibleForTesting`?** It documents a wider visibility, but the production API really is wider; any
code can call it. GlassBox keeps production private.

**Why not reflection?** Reflection uses strings, is not type-safe, breaks silently on renames, needs
`--add-opens` with modules and hides usages from your IDE's refactorings. GlassBox gives you plain method calls
and field accesses that the compiler checks.

**Why bytecode and not an annotation processor?** An annotation processor cannot change existing code, and
changing the compiler's AST (as Lombok does) ties a build to compiler internals. GlassBox leaves compilation
untouched: it copies the compiled classes and changes only access flags in the copy. Code, constant pool and
stack maps stay byte for byte the same.

**Does it slow down the build?** No — see "Fast" above; the Gradle task is also cacheable and up-to-date
checked.

## Documentation

| | |
|---|---|
| [docs/semantics.md](docs/semantics.md) | what is opened, how, and why some elements are not |
| [docs/configuration.md](docs/configuration.md) | every Gradle and Maven option |
| [docs/rules.md](docs/rules.md) | all diagnostics with id, severity and fix |
| [docs/release-safety.md](docs/release-safety.md) | how the guarantees are implemented and verified |
| [docs/ide.md](docs/ide.md) | IntelliJ IDEA, Eclipse, VS Code, NetBeans: features, setup, troubleshooting |
| [docs/development.md](docs/development.md) | building and testing GlassBox itself |
| [docs/design/concept.md](docs/design/concept.md) | historical design concept, written before any code existed; superseded where it differs from the docs above |

## Roadmap

| Release | Content |
|---|---|
| 1.0 | `@GlassBox` with `until` and `accept`, `@GlassBoxAudit`, `@GlassBoxFor` for classes of dependencies and other modules, access checks at compile time, javac plugin, Gradle and Maven plugins, leak verification, dispatch and framework analysis, JaCoCo, plugins for IntelliJ IDEA, Eclipse, VS Code and NetBeans: no false access errors, quick fixes, reflection rewrite |
| 1.0.x | marketplace publication of the IDE plugins |
| 1.1 | Spring proxy unwrapping, `@GlassBoxFor` for generated classes of the project itself, `mutable` and `until` for `@GlassBoxFor`, risk level and audit enforcement, budgets with ratchet, PR diff report, SARIF, presets |
| 1.2 | OpenRewrite migration from reflection, candidate report, company annotations |

## License

Apache License 2.0, see [LICENSE](LICENSE).

---

Created by [Christian Schnapka](https://www.linkedin.com/in/christian-schnapka/) ([GitHub](https://github.com/nolem)) · [Macstab GmbH](https://macstab.com)
