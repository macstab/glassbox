# GlassBox – Design Concept

| | |
|---|---|
| Status | Historical. Written before any code existed; superseded by the shipped behavior wherever the two differ. For current behavior see [rules.md](../rules.md), [semantics.md](../semantics.md), [configuration.md](../configuration.md) and [ide.md](../ide.md). |
| Date | 2026-11-29 |
| Scope | Annotations, javac plugin, transformer, analyses, Gradle and Maven plugins, Spring test support, IDE integrations |

## Known differences from the shipped code

This document was the starting point, not a spec that was implemented as written. Known places where the code
took a different path:

- **Interfaces can be opened.** §1 and the GB01xx table below treat interface and annotation types as a compile
  error (`GB0101`); the shipped javac plugin opens them, including private interface methods, with dispatch
  analysis covering implementing classes and conflicting default methods.
- **`module-info` gains exports in the test copy.** §7/JPMS below describes `module-info.class` as untouched,
  with `--add-exports` added to the test task instead; the shipped transformer widens the test copy of
  `module-info` itself to export every package with an opened element.
- **`GB0304` is `WARN`**, not `INFO` as in the rule table below.
- **No `glassbox-spring-test` module.** Spring proxy unwrapping (§5) is not built; it is still on the roadmap.
- **No `glassboxVerifyTests` task.** Verification runs as part of the tasks and goals in
  [configuration.md](../configuration.md), not as a separate task of that name.

GlassBox gives tests **direct, type-safe access to private members**, both of your own classes and of
third-party libraries, without reflection. Production bytecode and every published artifact stay
byte-identical to a build without GlassBox.

Testing private constructors, private state, private helpers and private members of libraries you do not
control is often the only way to test completely. Today that means `setAccessible`, string-based names and
failures that only surface at runtime after a refactoring or a library upgrade. GlassBox replaces that with
plain Java that the compiler checks.

```java
// Your own code: open at the declaration
class PriceCalculator {
    @GlassBox("discount rules are tested in isolation")
    private BigDecimal applyDiscount(BigDecimal p) { ... }
}

// Third-party code: open at the use site, in test code only
class PaymentServiceTest {
    @Autowired
    @GlassBoxFor(methods = { "setEndpoint", "reset.*" }, fields = "retryCount")
    private PaymentClient client;                      // class from a library

    @Test void retriesOnTimeout() {
        client.setEndpoint(wireMock.baseUrl());        // private in the library – no reflection
        assertThat(client.retryCount).isZero();
    }
}
```

---

## 1. Prior art

| Approach | Mechanism | Difference to GlassBox |
|---|---|---|
| `@VisibleForTesting` (Guava, AndroidX, JetBrains annotations) | Documentation, optionally lint | The production API really is wider. |
| `ReflectionTestUtils`, jOOR, Whitebox helpers | Runtime reflection, string names | Not type-safe; breaks at runtime on rename or upgrade; needs `--add-opens` under JPMS. |
| dp4j | Annotation processor rewriting tests into reflection | Relies on javac internals; still reflection. |
| testprivate | Interface + reflective proxy | Boilerplate per class; mapping by name. |
| Manifold `@Jailbreak` | javac plugin generating reflection at the use site | Reflection at runtime; compiler plugin that rewrites code. |
| OpenSesame | javac/Gradle plugin turning accessors into `invokedynamic` | Aimed at third-party internals for modding; rewrites call sites. |
| Fabric Access Wideners, Forge Access Transformers, ModAccessor | Widen access in dependency bytecode | Change what runs in production; Minecraft ecosystem. |
| SpongePowered Mixin | Runtime bytecode weaving (`@Shadow`, `@Inject`) | Runtime agent, production-oriented. |
| Kotlin `internal` | Compiler feature | Kotlin only, module-wide, no `private`. |
| JetBrains / IntelliJ | — | No feature that widens visibility for tests only. |

No existing tool for Java combines: test-scoped bytecode only, no reflection, own **and** third-party code,
compile-time enforcement of an access policy, and a proof on every build that nothing leaks.

Sources: [Manifold](https://manifold.systems/), [OpenSesame](https://github.com/lukebemish/OpenSesame),
[dp4j](https://github.com/gk2go/dp4j), [testprivate](https://github.com/dimpon/testprivate),
[ModAccessor](https://github.com/vfyjxf/ModAccessor),
[Guava @VisibleForTesting](https://guava.dev/releases/30.1-jre/api/docs/com/google/common/annotations/VisibleForTesting.html),
[Kotlin visibility](https://kotlinlang.org/docs/visibility-modifiers.html).

---

## 2. Verified tool versions (2026-11-29)

| Component | Version | Note |
|---|---|---|
| Gradle (own build) | **9.9.3** | Always the latest release; Kotlin DSL only |
| Gradle (plugin compatibility) | 8.13, 8.14.x, 9.x | TestKit matrix |
| ASM | **9.11.1** | Class files up to major 72 (Java 28) |
| Maven 3 | 3.9.16 | |
| Maven 4 | 4.0.0-rc-7 | No final release yet; preview job in the matrix |
| JDK (consumer) | 17, 21, 25 required; latest GA best-effort | |

---

## 3. Two annotations, one model

| Annotation | Where | Opens | Retention |
|---|---|---|---|
| `@GlassBox` | main code, at the declaration | own classes | `CLASS` (read by the transformer from bytecode) |
| `@GlassBoxFor` | test code, at a field, local variable, parameter or test class | third-party classes and own generated code | `CLASS` (test code is never part of a production artifact) |

Both share one rule engine, one rule-ID catalog (§12) and one report.

### 3.1 `@GlassBox`

Artifact `glassbox-annotation`, `compileOnly`/`provided`, no dependencies.

```java
@Retention(RetentionPolicy.CLASS)
@Target({TYPE, FIELD, METHOD, CONSTRUCTOR, RECORD_COMPONENT})
@Documented
public @interface GlassBox {
    String PACKAGE = "package", PROTECTED = "protected", PUBLIC = "public";
    String READ = "read", WRITE = "write", CALL = "call", REFERENCE = "reference", NEW = "new", EXTEND = "extend";
    String OVERRIDE = "override", FRAMEWORK = "framework";

    String   value()            default "";        // reason; shown in reports
    String   visibility()       default PUBLIC;    // PACKAGE | PROTECTED | PUBLIC
    boolean  all()              default false;     // types: fields, methods, constructors, direct nested types
    boolean  fields()           default false;     // types only
    boolean  methods()          default false;     // types only
    boolean  constructors()     default false;     // types only
    boolean  types()            default false;     // types only: direct nested types
    String[] testPackages()     default {};        // regex, full match, placeholders (§5)
    String[] testClasses()      default {};
    String[] denyTestPackages() default {};
    String[] denyTestClasses()  default {};
    String[] allow()            default {};        // access kinds (§5.3)
    String[] deny()             default {};
    String   until()            default "";        // project version from which this is no longer allowed
    String[] accept()           default {};        // OVERRIDE | FRAMEWORK, requires value()
}
```

**Attributes are primitives, `String` and `String[]` only.** The annotation is stored in the published jar.
A downstream consumer compiling against that jar without `glassbox-annotation` gets javac warnings for enum or
`Class` attributes ("unknown enum constant … class file not found"). The constants above give enum-like
usage (`visibility = GlassBox.PACKAGE`) without that problem; the javac plugin rejects invalid values.

**Everything in `@GlassBox` is readable in the published bytecode.** Sensitive governance data goes into
`@GlassBoxAudit` (§9.1), which has `SOURCE` retention.

### 3.2 `@GlassBoxFor`

Artifact `glassbox-api`, test scope only. Because test code is never published, real enums and class literals
are allowed.

```java
@Retention(RetentionPolicy.CLASS)
@Target({FIELD, LOCAL_VARIABLE, PARAMETER, TYPE})
@Repeatable(GlassBoxFor.List.class)
public @interface GlassBoxFor {
    Class<?>     type()         default void.class; // on a test class: the type to open
    String       typeName()     default "";         // for types without a class literal (private nested)
    String[]     methods()      default {};         // regex on method names
    String[]     fields()       default {};         // regex on field names
    String[]     constructors() default {};         // regex on the parameter list, e.g. "\\(java\\.lang\\.String\\)"
    String[]     types()        default {};         // regex on direct nested type simple names
    boolean      inherited()    default false;      // also open superclasses inside the same library
    Visibility   visibility()   default Visibility.PUBLIC;
    String[]     mutable()      default {};         // regex of instance fields whose `final` is removed
    Access[]     allow()        default {};
    Access[]     deny()         default {};
    boolean      unwrap()       default true;       // unwrap DI proxies automatically (§7)
    String       reason()       default "";
    Risk         risk()         default Risk.UNRATED;
    String       ticket()       default "";
    String       until()        default "";
    Conflict[]   accept()       default {};
}
```

- **No selector means all.** Without `methods`, `fields`, `constructors` or `types`, all declared members
  of the type are opened (§4.3 lists the exclusions).
- On a field, variable or parameter the type comes from the declaration. On a test class `type` or
  `typeName` is required; that form covers static methods, constructors and private nested types.
- **Attribute values must be literals.** They are collected by parsing, before type checking (§6). A constant
  reference is a compile error.
- An interface-typed field is a compile error: private members of the implementation are not reachable
  through it. The message asks for the implementation type.

---

## 4. Semantics

### 4.1 Elements

| Element | `@GlassBox` | `@GlassBoxFor` (`all`) |
|---|---|---|
| Top-level class (package-private) | becomes `visibility` | — (the type itself is usable already, or opened via `typeName`) |
| Nested/inner class | becomes `visibility`, including its `InnerClasses` entry in **every** class file that has one | via `types` / `typeName` |
| Record / record component | type / backing field | fields |
| Enum type, fields, methods | opened | opened |
| Enum constructor | compile error | skipped |
| Field | opened; `final`/`static` kept | opened; `final` removed only for `mutable` instance fields |
| Method | opened; dispatch analysis (§8.1) | opened; dispatch analysis |
| Constructor | opened | opened |
| Interface / annotation type and their members | compile error | private interface methods skipped (§4.3) |
| Already visible enough | warning, no-op | no-op |
| Synthetic, bridge, `lambda$…`, local and anonymous classes, `module-info`, `package-info`, `<clinit>` | never touched | never touched |

Opening a type does **not** open its constructors, including the implicit default constructor and
the implicit canonical constructor of a record, which javac gives the type's original visibility. Use
`constructors = true` (or `all = true`) or annotate the constructor; the javac plugin points this out.

Widening only goes up: `private` → `package` → `protected` → `public`. Only access flags change (plus `final`
for `mutable`), never names, descriptors, signatures, annotations or code. Untouched classes are copied byte
for byte; touched classes go through `ClassReader` → `ClassWriter(reader, 0)` without frame recomputation.

### 4.2 Compile-time constants

`static final` primitives and Strings with a `ConstantValue` attribute are inlined by javac. Opening them lets
tests name them; it does not change behaviour. `mutable` on them is a compile error. The usage scanner reports
them as "constant, usage not detectable".

### 4.3 What `all` does not open in `@GlassBoxFor`

| Excluded | Reason |
|---|---|
| synthetic members, bridges, `lambda$…`, `<clinit>` | compiler internals |
| private interface methods | a public non-abstract interface method is a `default` method and changes inheritance for every implementor |
| enum constructors | JVM rule |
| members of superclasses | only with `inherited = true`; accessing such a member without it gives `GB0207` |

### 4.4 Third-party jars

| Topic | Handling |
|---|---|
| Signed jars | signature files are removed from the **test copy** only; reported as `GB0304` |
| Multi-release jars | entries under `META-INF/versions/N/` are transformed as well |
| JPMS | exports are unchanged; on the module path the plugin adds `--add-exports` to the test task |
| JDK classes (`java.*`, `jdk.*`, `jrt:`) | not supported, compile error `GB0204` |
| Library upgrade removes a member | regex without a match is a compile error with suggestions (`GB0203`) |

---

## 5. Access rules

### 5.1 Regular expressions

- Always **full match** (`Pattern.matcher(name).matches()`).
- Lists: one entry has to match. Several lists: all non-empty lists have to match.
- **Deny wins over allow.**
- Element rules and global rules apply together; an element can only narrow the global policy.
- Invalid patterns are compile errors (javac plugin) or configuration errors (build plugin).

### 5.2 Placeholders

Replaced with the values of the declaring class, quoted with `Pattern.quote`.

| Placeholder | Example for `com.acme.pricing.PriceCalculator.RateKey` |
|---|---|
| `{package}` | `com.acme.pricing` |
| `{class}` | `RateKey` |
| `{outer}` | `PriceCalculator` |
| `{fqcn}` | `com.acme.pricing.PriceCalculator.RateKey` |
| `{member}` | member name |
| `{module}` | Gradle project name / Maven `artifactId` |

`testClasses = "{class}(Test|IT)"` means: only the class's own tests may use it.

### 5.3 Access kinds

| Target | Kinds |
|---|---|
| Field | `READ`, `WRITE` |
| Method | `CALL`, `REFERENCE` (method reference) |
| Constructor | `NEW` |
| Type | `NEW`, `EXTEND`, `REFERENCE` |

### 5.4 Scope of `@GlassBoxFor`

Opening happens per class on the test classpath. The javac plugin enforces that **only test classes that
declare `@GlassBoxFor` for a type may use its opened members**. If several test classes declare the same type,
the union is opened and each class may use only what it declared. Without restrictions in the policy, any test
class may declare `@GlassBoxFor`.

---

## 6. Compile-time enforcement

All checks that can be decided per source file run **inside the compilation** and are reported at the source
line, like a javac error:

```
PaymentServiceTest.java:23: error: [GB0201] PaymentClient.setEndpoint(String) is private;
    this test class has no @GlassBoxFor(PaymentClient.class)
        client.setEndpoint(url);
              ^
```

**Mechanism: a javac plugin** (`com.sun.source.util.Plugin`, public API, the same mechanism as ErrorProne and
NullAway). It only reads trees and reports diagnostics; it never modifies trees or output. The build plugins add
it to the processor path and pass `-Xplugin:GlassBox` plus the serialized policy file (declared as a task input,
so build cache and up-to-date checks stay correct). A test proves that main class files are byte-identical with
and without the javac plugin. This replaces the read-only annotation processor from the original prompt.

| Compilation | Checks |
|---|---|
| main (`@GlassBox`, `@GlassBoxAudit`) | supported target, attribute combinations, valid values and regexes, `targets` deny lists, secret rules, required audit data |
| test (`@GlassBoxFor`, accesses) | valid annotation, type allowed, every regex matches a member, every access to an opened member comes from a declaring test class, test class/package policy, access kinds, test subclasses without dispatch conflict, `inherited` hint |

**Checks that need the whole test suite** (unused, budget, report) run on the complete test bytecode in
`glassboxVerifyTests`, directly after test compilation and before every test run. Reason: incremental
compilation passes only changed files to javac, so global facts cannot be computed inside the compiler.

**Collection before compilation.** `glassboxScan` parses test sources with `JavacTask.parse()` (no type
checking, no classpath needed) and collects all `@GlassBoxFor` declarations so the libraries can be transformed
before the tests compile. Imports resolve type names; wildcard imports are resolved against the classpath and
an ambiguity is a compile error. The scan never reports errors itself: invalid declarations are skipped and
the javac plugin reports them at the right line.

---

## 7. Spring proxies (`unwrap`)

A field injected with `@Autowired` may hold a CGLIB proxy. Field access through a proxy reads the proxy's own,
uninitialized fields, a silent error. With `unwrap = true` (default):

- a proxy is replaced by its ultimate target; a non-proxy is left alone,
- mechanism: a Spring `TestExecutionListener`, registered through `META-INF/spring.factories`, running after
  dependency injection; works with JUnit 5, JUnit 4 and TestNG without `@ExtendWith`,
- artifact `glassbox-spring-test`, added to the test runtime classpath only when `spring-test` is present.

**Consequence:** after unwrapping, *all* calls through that field bypass the advice (transactions, caching,
security). The listener reports exactly which advisors are bypassed:

```
[GB0401] PaymentServiceTest.client: proxy unwrapped – bypassed: TransactionInterceptor, CacheInterceptor
```

Severity default `WARN`. Other containers (CDI, Micronaut, Quarkus) plug in through an SPI `ProxyUnwrapper`.

---

## 8. Behaviour safety

### 8.1 Dispatch analysis (`GB0301`, default `ERROR`)

**Verified finding:** since JDK 11 javac emits `invokevirtual` for private methods, also for calls inside the
same class. Measured with javac 21 and 25:

```java
class A { private String m() { return "A.m"; }  String callSelf() { return m(); } ... }
class B extends A { public String m() { return "B.m"; } }
```

| Call | Bytecode | Original | After widening |
|---|---|---|---|
| `this.m()` inside `A` | `invokevirtual` | `A.m` | **`B.m`** |
| `other.m()` inside `A` | `invokevirtual` | `A.m` | **`B.m`** |
| from a nested class | `invokevirtual` | `A.m` | **`B.m`** |

The verifier accepts this (`-Xverify:all`); behaviour changes silently. The assumption in the original prompt
("existing `invokespecial` calls stay valid") does not hold for current javac.

**Rule:** a conflict exists when a subclass declares the same name and descriptor **and** at least one
`invokevirtual`/`invokeinterface` call site targets the method. Class files below version 55 use
`invokespecial` for private calls and do not change behaviour.

**Scope:** the library, the own main code **and the test code** (a test subclass of an opened type is checked
by the javac plugin). Further cases:

| Case | Before | After |
|---|---|---|
| package-private `m()` in `A`, subclass in another package declares `m()` | no override | override |
| `B extends A implements I`, `I` has `default m()`, `A` has `private m()` | `I.m()` | `A.m()` |
| `protected` → `public` | virtual | no change |

The message names both classes, name, descriptor and the way out (`methods` regex or `accept`).

### 8.2 Framework analysis (`GB0302`, default `ERROR`)

If an opened element or its declaring class carries an annotation from a known framework package, the build
fails: `org.springframework.**`, `jakarta.persistence`, `javax.persistence`, `jakarta.transaction`,
`jakarta.ejb`, `jakarta.json.bind`, `com.fasterxml.jackson`, `tools.jackson`, `io.micronaut`, `io.quarkus`,
`jakarta.enterprise`, `jakarta.inject`. Reason: proxies intercept public methods, serializers pick up public
fields, reflection returns more members. The list is extensible; single entries can be allowed.

### 8.3 Mockito

Opened methods become interceptable. Spies behave the same; `verify` sees additional calls and
`when(spy.formerlyPrivate())` becomes possible. Covered by tests and documented.

---

## 9. Governance

### 9.1 `@GlassBoxAudit` (proposed, option B)

```java
@Retention(RetentionPolicy.SOURCE)
public @interface GlassBoxAudit { int risk() default 0; String ticket() default ""; }
```

`SOURCE` retention: risk ratings and ticket ids never reach the published jar. A parse task over main sources
(incremental via `InputChanges`, handles deleted files) collects them into the build-side report. The javac
plugin validates them.

### 9.2 Risk levels

`UNRATED` (0, default), `LOW` (1), `MEDIUM` (2), `HIGH` (3), `CRITICAL` (4). Policy can require a rating,
cap the maximum, map labels to company vocabulary and attach stricter rules from a level upwards.

### 9.3 Further rules

| Rule | Behaviour |
|---|---|
| `until` | from the given project version on: `ERROR`, `WARN` or `CLOSE` (stop opening). SemVer comparison; `2.0.0-SNAPSHOT < 2.0.0`. The build never edits sources. |
| `accept` | accepts a single override or framework conflict for one element; requires a reason; can be forbidden globally |
| unused | `@GlassBox`/`@GlassBoxFor` that no test uses; default `NONE` |
| budget | max per class, per module, total across the build (aggregation compatible with Gradle Isolated Projects) |
| ratchet | the count may only go down against `glassbox-baseline.json` |
| diff report | Markdown of the change against the baseline, for PR comments; GitHub Action provided |
| SARIF | violations as SARIF for code-scanning annotations in PRs |
| presets | `lenient`, `default`, `strict`, `regulated` |

Severities for every rule: `NONE | INFO | WARN | ERROR`.

---

## 10. Configuration

```kotlin
glassbox {
    suites.set(listOf("test"))
    preset("default")

    targets {
        deny(".*\\.api\\..*", ".*\\.security\\..*")
    }
    members {
        deny(".*(password|secret|token|privateKey).*")
        denyTypes("char\\[\\]", "javax\\.crypto\\..*")
    }
    access {
        testClasses.set(listOf("{class}(Test|IT)"))
        testPackages.set(listOf("com\\.acme\\..*"))
    }
    rules {
        override.set(Severity.ERROR)
        framework.set(Severity.ERROR)
        unused.set(Severity.NONE)
        proxyUnwrap.set(Severity.WARN)
    }
    failOnLeak.set(true)
}
```

Maven uses the same model in `<configuration>`.

---

## 11. Release safety

- Transformed own classes: `build/glassbox/classes/<suite>`, `target/glassbox-classes`. Transformed libraries:
  Gradle artifact transforms on the test classpaths, `target/glassbox-deps/`. Never an output of the main source
  set; never `target/test-classes`.
- Only the configured test suites are rewired. `jar`, `sourcesJar`, `javadocJar`, `components.java`,
  publications, `testFixtures`, Maven `package`/`install`/`deploy` stay untouched.
- `verifyGlassBoxNoLeak` (Gradle: part of `check`, before every `publish*`; Maven: `verify` goal) checks every
  produced jar including `bootJar`, `shadowJar`, `war` and assemblies: own classes byte-identical to the compiler
  output, every bundled dependency byte-identical to the resolved artifact. Disabling requires
  `failOnLeak = false` and logs a warning.

---

## 12. Rule-ID catalog (draft)

Every diagnostic has a stable id, a default severity, an example, a fix and a documentation page. SARIF,
`accept`, IDE and docs use the same ids.

| Id | Default | Meaning |
|---|---|---|
| GB0101 | ERROR | unsupported target (interface, annotation type, enum constructor) |
| GB0102 | WARN | element already visible enough |
| GB0103 | ERROR | invalid `visibility` value or not a widening |
| GB0104 | ERROR | invalid attribute combination |
| GB0105 | ERROR | invalid regular expression |
| GB0106 | ERROR | target denied by policy |
| GB0107 | ERROR | member denied by name or type rule |
| GB0108 | ERROR | required audit data missing |
| GB0109 | ERROR | risk above the allowed maximum |
| GB0110 | ERROR | `accept` without a reason |
| GB0111 | INFO | type opened, implicit constructor keeps its visibility |
| GB0201 | ERROR | access to an opened member without a declaration in this test class |
| GB0202 | ERROR | test class or package not allowed |
| GB0203 | ERROR | regex matches no member |
| GB0204 | ERROR | type cannot be opened (JDK class, interface-typed field, denied) |
| GB0205 | ERROR | attribute value is not a literal |
| GB0206 | ERROR | access kind denied |
| GB0207 | ERROR | member declared in a superclass, `inherited = true` needed |
| GB0208 | ERROR | ambiguous type name |
| GB0209 | ERROR | `mutable` on a static or constant field |
| GB0301 | ERROR | dispatch conflict |
| GB0302 | ERROR | framework conflict |
| GB0303 | ERROR | unsupported class-file version |
| GB0304 | INFO | jar signature removed from test copy |
| GB0401 | WARN | proxy unwrapped, advisors bypassed |
| GB0501 | NONE | unused |
| GB0502 | ERROR | expired (`until`) |
| GB0503 | ERROR | budget exceeded |
| GB0504 | ERROR | baseline exceeded (ratchet) |
| GB0601 | ERROR | leak detected |
| GB0602 | WARN | leak verification disabled |

---

## 13. Platform support and non-goals

- Class files: up to the maximum of the bundled ASM (9.11.1: 72); newer versions fail with `GB0303`.
- Languages: Java tests against Java or JVM bytecode. Kotlin **tests** are not supported (kotlinc reads
  visibility from `@kotlin.Metadata`, not from access flags). Kotlin libraries opened for Java tests work.
- JPMS: `module-info.class` is skipped; whitebox tests work; blackbox tests see exported packages only.
- JaCoCo: report and verification tasks point at the transformed classes; line coverage is proven identical.
- Non-goals: Android, Groovy/Kotlin test sources, production use, JDK classes.
- Removing GlassBox: remove the plugin; tests that use opened members stop compiling; the OpenRewrite recipe
  (0.3) reverts to reflection-free alternatives where possible.

---

## 14. IDE integration

| IDE | Approach |
|---|---|
| IntelliJ IDEA | `com.intellij.lang.java.javaErrorFilter` (2025.2+) suppresses access errors for opened members only where the rules allow; completion contributor; quick-fix "Annotate with @GlassBox" / "Add @GlassBoxFor"; same rule engine as the javac plugin. Release 0.1. |
| Eclipse | JDT reports private access as a mandatory error with no suppression API. Only precedent: a Java agent patching JDT (Lombok). Spike with hard acceptance criteria. |
| VS Code | JDT LS, reuses the Eclipse agent; also other JDT LS clients. |
| NetBeans | nb-javac in-process; spike. |

References: [Controlling highlighting](https://plugins.jetbrains.com/docs/intellij/controlling-highlighting.html),
[Java highlighting API 2025.1/2025.2](https://platform.jetbrains.com/t/problems-stemming-from-new-classes-in-com-intellij-java-codeserver-highlighting/794).

---

## 15. Pipeline per test suite

```
compileJava            javac plugin checks @GlassBox (output byte-identical)
glassboxClasses        open own classes                    ┐ dispatch analysis over
glassboxScan           parse test sources                  │ library + main + test
glassboxLibraries      open library jars (artifact transform)
compileTestJava        javac plugin checks @GlassBoxFor, accesses, policy
glassboxVerifyTests    unused, budget, report
test                   Spring listener unwraps proxies
verifyGlassBoxNoLeak   no opened byte in any produced artifact
```

---

## 16. Module layout

```
glassbox/
├─ build-logic/              convention plugins (included build)
├─ glassbox-annotation/      @GlassBox, @GlassBoxAudit (no dependencies)
├─ glassbox-api/             @GlassBoxFor, Visibility, Access, Risk, Conflict (test scope)
├─ glassbox-rules/           neutral element model + rule engine (no ASM, no javac); shared by all adapters
├─ glassbox-core/            ASM transformer, dispatch/framework analysis, usage scanner, report
├─ glassbox-javac/           javac plugin (compile-time diagnostics)
├─ glassbox-gradle-plugin/   plugin id com.macstab.glassbox; ASM shaded
├─ glassbox-maven-plugin/    goals; ASM shaded
├─ glassbox-spring-test/     proxy unwrapping TestExecutionListener
├─ ide/                      intellij, jdt, vscode, netbeans (separate builds)
├─ examples/
└─ docs/
```

Coordinates: group and Java package `com.macstab.glassbox`, plugin id `com.macstab.glassbox`, Apache-2.0,
version `0.1.0`.

---

## 17. Releases

| Release | Content |
|---|---|
| 0.1 | `@GlassBox`, `@GlassBoxFor` (open), javac plugin, Gradle, Maven, leak verification, dispatch and framework analysis, `accept`, access rules with regex/placeholders/deny lists, unused, JSON report, rule catalog, Spring unwrap, IntelliJ plugin |
| 0.2 | `until`, `@GlassBoxAudit`, risk, ticket, budget, ratchet, baseline, diff report, SARIF, presets |
| 0.3 | OpenRewrite recipe, candidate report, meta-annotations, policy artifact, adding methods to library classes (`@Add`/`@Shadow`), JDT agent |
| later | hooks into existing methods, NetBeans, trend, CODEOWNERS |

## 18. Quality bar

Every release must show results, not intentions:

- corpus test: real jars (Spring, Guava, Hibernate, Jackson, Netty) transformed, every class checked with
  `CheckClassAdapter` and loaded with verification,
- fuzzing of the transformer with generated class files,
- mutation testing (PIT) on `glassbox-core` and `glassbox-rules` with an enforced threshold,
- shared rule test suite run against every adapter (ASM, javac, IntelliJ PSI),
- dispatch runtime matrix on JDK 17, 21, 25 including pre-55 class files,
- byte-identity of main output with and without the javac plugin,
- JMH benchmarks: 10,000 classes in under 2 s; artifact transform of a 5 MB jar in under 300 ms,
- every documentation page backed by a running example in CI.
