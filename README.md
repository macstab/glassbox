# GlassBox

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
  the main source set. Every build proves it: `jar`, sources, javadoc, Spring Boot jars, `test-jar` and every
  published artifact are checked against the compiler output.
- **Correct.** Opening a method can change virtual dispatch (since Java 11 even `this.m()` compiles to
  `invokevirtual`). GlassBox detects every such case across your code and fails the build.
- **Compile-time feedback.** A javac plugin reports invalid declarations at the source line.
- **Gradle and Maven.** Gradle 8.13, 8.14 and 9.x; Maven 3.9 and Maven 4. Java 17, 21, 25, the latest release
  and early-access builds.
- **Fast.** 10,000 classes in about 1.2 seconds; Gradle build cache and configuration cache compatible.

> Status: `0.1.0-SNAPSHOT`, not yet published. See the [roadmap](#roadmap).

## Contents

- [Setup in 30 seconds](#setup-in-30-seconds)
- [What can be opened](#what-can-be-opened)
- [Release safety](#release-safety)
- [Configuration](#configuration)
- [JaCoCo, JPMS, IDEs](#jacoco-jpms-ides)
- [Limitations](#limitations)
- [FAQ](#faq)
- [Documentation](#documentation)

## Setup in 30 seconds

### Gradle (Kotlin DSL)

```kotlin
plugins {
    java
    id("com.macstab.glassbox") version "0.1.0"
}

dependencies {
    compileOnly("com.macstab.glassbox:glassbox-annotation:0.1.0")
}
```

That is all. `./gradlew build` compiles your code, opens the annotated elements in
`build/glassbox/classes/main`, runs the tests against them and verifies the jars.

### Maven

```xml
<dependency>
  <groupId>com.macstab.glassbox</groupId>
  <artifactId>glassbox-annotation</artifactId>
  <version>0.1.0</version>
  <scope>provided</scope>
</dependency>

<plugin>
  <groupId>com.macstab.glassbox</groupId>
  <artifactId>glassbox-maven-plugin</artifactId>
  <version>0.1.0</version>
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

Runnable examples: [`examples/`](examples) (Gradle basic, multi-module and JPMS; Maven basic and JPMS).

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

Rejected at compile time: interfaces, annotation types and their members, enum constructors, local and anonymous
classes. Synthetic members, bridges, lambda bodies and `module-info` are never touched. Opening a type does not
open its implicit constructor; add `constructors = true`.

Details: [docs/semantics.md](docs/semantics.md).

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

Maven uses the same options in `<configuration>`. All patterns are regular expressions that must match the whole
name. Reference: [docs/configuration.md](docs/configuration.md).

## JaCoCo, JPMS, IDEs

- **JaCoCo:** coverage is recorded against the opened bytes; GlassBox points the report and verification tasks
  (Gradle) and goals (Maven) at them. Line coverage is proven identical to a build without GlassBox.
- **JPMS:** `module-info` is copied unchanged. Whitebox tests work on the class path (Gradle's default) and
  patched into the module (Maven Surefire's default). Blackbox test modules see exported packages only.
- **IDEs:** IntelliJ IDEA, Eclipse and VS Code check access on the source and show errors for opened members until
  the GlassBox IDE plugins are available. Delegate build and test runs to Gradle or Maven; see
  [docs/ide.md](docs/ide.md).

## Limitations

- **Interfaces** and their members cannot be opened; a public non-abstract interface method is a default method.
- **Enum constructors** cannot be opened; the JVM forbids instantiating enums.
- **Dispatch:** if a subclass declares a method with the same signature, opening the private method makes the
  subclass override it. GlassBox fails the build (`GB0301`) unless you accept it explicitly.
- **Framework annotations** (Spring, JPA, Jackson, CDI, …) on an opened element fail the build (`GB0302`):
  proxies intercept public methods, serializers pick up public fields.
- **Compile-time constants** are inlined by javac; opening them lets tests name them, nothing more.
- **Kotlin tests** are not supported: kotlinc reads visibility from Kotlin metadata, not from access flags.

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

**Does it slow down the build?** 10,000 classes take about 1.2 seconds; the Gradle task is cacheable and
up-to-date checked.

## Documentation

| | |
|---|---|
| [docs/semantics.md](docs/semantics.md) | what is opened, how, and why some elements are not |
| [docs/configuration.md](docs/configuration.md) | every Gradle and Maven option |
| [docs/rules.md](docs/rules.md) | all diagnostics with id, severity and fix |
| [docs/release-safety.md](docs/release-safety.md) | how the guarantees are implemented and verified |
| [docs/ide.md](docs/ide.md) | IntelliJ IDEA, Eclipse, VS Code |
| [docs/development.md](docs/development.md) | building and testing GlassBox itself |
| [docs/design/concept.md](docs/design/concept.md) | the full design, including upcoming features |

## Roadmap

| Release | Content |
|---|---|
| 0.1 | `@GlassBox` with expiry (`until`) and `accept`, `@GlassBoxAudit`, javac plugin, Gradle and Maven plugins, leak verification, dispatch and framework analysis, JaCoCo |
| 0.2 | `@GlassBoxFor` for third-party classes, Spring proxy unwrapping, IntelliJ plugin, risk level and audit enforcement, budgets with ratchet, PR diff report, SARIF, presets |
| 0.3 | OpenRewrite migration from reflection, candidate report, company annotations, Eclipse and VS Code |

## License

Apache License 2.0, see [LICENSE](LICENSE).
