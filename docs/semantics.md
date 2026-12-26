# Semantics

## Mechanism

The main compilation is unchanged; the javac plugin only reports. `GlassBoxTransformer` then copies the
compiled classes to `build/glassbox/classes/main` (Gradle) or `target/glassbox-classes` (Maven) and rewrites
the visibility bits (`ACC_PUBLIC`, `ACC_PROTECTED`, `ACC_PRIVATE`) of every planned element in the copy. The
`ClassWriter` is built from the `ClassReader` without `COMPUTE_FRAMES`/`COMPUTE_MAXS`: code, `StackMapTable`,
signatures and the existing annotations stay byte for byte, and untouched class files are copied as files. The one
addition is an invisible `GlassBoxOpened` annotation on every class the transformer opens, which the leak check
([release safety](release-safety.md)) uses to recognise a copy.
Only test compilation and test execution see the copy.

## Targets

| Element | Change in the copy |
|---|---|
| Top-level type (class, interface, enum, record, annotation type) | `ACC_PUBLIC`; JVMS §4.1 allows nothing else, so `PROTECTED` is `GB0103` |
| Nested type | own flags and every `InnerClasses` entry, see [nested types](#nested-types) |
| Field, method, constructor | visibility bits only; `final`, `static`, `ConstantValue` stay |
| Record component | the private backing field; the accessor is public already, and the copy of `@GlassBox` javac puts on the implicit accessor is ignored, so a finding is reported once, on the field |
| Private interface method | always `ACC_PUBLIC` (JVMS §4.6: interface methods are `public` or `private`); an instance method becomes a `default` method |
| Sealed type with `unseal = true` | `PermittedSubclasses` dropped |
| `module-info.class` | see [modules](#modules) |
| `META-INF/versions/<n>/` copies | rewritten with the plan of their base class |

Never opened: enum constructors, local and anonymous classes, synthetic members (`GB0101` when annotated),
bridges (the copy of `@GlassBox` javac puts on a bridge is ignored; the bridged method is opened on its own),
`<clinit>`, `package-info`. A request that does not widen is `GB0102`.

## `@GlassBox`

`CLASS` retention; targets `TYPE`, `FIELD`, `METHOD`, `CONSTRUCTOR`, `RECORD_COMPONENT`. Attributes are strings,
booleans and string arrays only, so projects compiling against the published jar without GlassBox get no javac
warnings about missing enum or `Class` types; constants such as `GlassBox.PACKAGE` replace enums.

```java
@GlassBox(
    value = "why tests need it",        // reason, required and non-blank (GB0112), stored in the class file and the report
    visibility = GlassBox.PACKAGE,       // PACKAGE, PROTECTED, PUBLIC (default)
    all = true,                          // types only: fields, methods, constructors, direct nested types
    unseal = true,                       // sealed types only
    until = "2.0.0",                     // expiry
    accept = GlassBox.OVERRIDE)          // accepted conflict, needs a reason
```

- Every `@GlassBox` needs a reason, `@GlassBox("why")` in the short form; none or only whitespace is `GB0112`. With
  `accept` and no reason it is `GB0110`. The same holds for the `reason` of `@GlassBoxFor`. `severities` can
  lower `GB0112` to a warning.
- `visibility` only widens. `PACKAGE` limits use to same-package tests through javac's own check (JLS §6.6).
- `all`, `fields`, `methods`, `constructors`, `types` select members of the annotated type, not recursively;
  on a member they are `GB0104`. A member's own `@GlassBox` wins. Selected members pass the `members` deny
  rules (`GB0107`).
- Implicit constructors (default, canonical record) keep their visibility unless `constructors = true`; the
  javac plugin reports `GB0111`.
- `unseal` on a member or non-sealed type is `GB0104`. Tests that `switch` over the type need a `default`.
- `until` is compared with the project version (`2.0.0-SNAPSHOT < 2.0.0`); reached, it
  is `GB0502`, and with `closeExpired` the element is no longer opened. The version comes from
  `project.version` beside `policy.json`, not from the policy itself; the javac plugin receives it only when
  `requiredAttributes` lists `until` ([configuration](configuration.md#the-project-version)).
- How a version is read. `until` is one or more numeric segments separated by dots (`2`, `2.0`, `2.0.0`,
  `1.2.3.4`), compared by value (`01.2.3` is `1.2.3`) and missing segments counting as 0 (`2.0` equals `2.0.0`),
  then an optional pre-release after `-` and optional build metadata after `+` (`1.4.2-rc.1+build.7`), both
  dot-separated identifiers of letters, digits and `-`; the build metadata is ignored. Anything else (`2.0,1`,
  `1..0`, `2.0.0-rc_1`, `2.0.0-rc..1`, `6.4.0.Final`) is `GB0103`; an empty identifier in the pre-release or in
  the build metadata is invalid. The project version is read leniently: a semantic
  version is read as such; otherwise a known pre-release marker after the leading numbers (`CR`, `M`, `Alpha`,
  `Beta`, `RC`, `SNAPSHOT`, `BUILD-SNAPSHOT`, any case, optional number, separated by `.` or `-`) makes it a
  pre-release, below the release of the same numbers; any other qualifier is cut and ignored. `Final`, `RELEASE`
  and `GA` (any case) count as the release in the dot form (`6.4.0.Final`) and as the only pre-release part of a
  semantic version (`6.4.0-Final`). A marker becomes the semantic pre-release `name.number` in lower case, `CR` as
  `rc`, the number without leading zeros (`6.4.0.RC2` is `6.4.0-rc.2`); `SNAPSHOT` and `BUILD-SNAPSHOT` become
  `SNAPSHOT`.
- When the project version reaches `until`. The project version reaches `until` when it is not below it by the
  semantic-versioning rules (`2.0.0-SNAPSHOT < 2.0.0-rc.1`, so `until = "2.0.0-rc.1"` is not reached). There is
  one exception: when both versions have the same numbers and the pre-release of both is a release-stage marker
  (`alpha < beta < M < RC = CR`, any case, at most one number, separated by `.` or `-`), the stage decides and the same
  stage is ordered by number. Project `6.4.0.RC2` is therefore below `until = "6.4.0-RC3"`, `6.4.0.RC9` is below
  `6.4.0-RC10`, and `6.4.0.RC3` reaches `6.4.0-RC3`. `SNAPSHOT`, a marker with more than one number (`rc.1.5`) and any other pre-release on either side are
  compared by the semantic-versioning rules, except that pre-release identifiers are compared without regard to case
  and that numbers are lowest, then `SNAPSHOT`, then any other word, whereas Maven and Gradle put a snapshot above a release
  candidate (project `2.0.0-SNAPSHOT` does not reach `until = "2.0.0-RC2"` or `"2.0.0-rc2"`). A project version that does not start with a number cannot be
  compared: `GB0502` is then a warning that says `until` is not checked.

  | Version | Counts as | Compared |
  |---|---|---|
  | `2.0.0-SNAPSHOT`, `2.0.0-rc.1` | pre-release of `2.0.0` | below `2.0.0`; project `2.0.0-SNAPSHOT` does not reach `until = "2.0.0-rc.1"` |
  | `6.4.0.CR1`, `5.0.0.M1`, `3.0.0.Alpha1`, `5.0.0.RC2`, `1.0.0.BUILD-SNAPSHOT` (project version only) | pre-release `rc.1`, `m.1`, `alpha.1`, `rc.2`, `SNAPSHOT` of `6.4.0`, `5.0.0`, ... | below `6.4.0`, `5.0.0`, ...; `until = "6.4.0"` is not yet reached; `6.4.0.RC2` does not reach `until = "6.4.0-RC3"` |
  | `6.4.0.Final`, `5.3.0.RELEASE`, `1.0.0.GA`, `6.4.0-Final`, `5.3.0-release`, `1.0.0-GA` (project version only) | `6.4.0`, `5.3.0`, `1.0.0` | equal to `6.4.0`, `5.3.0`, `1.0.0` |
  | `1.2.3-4-gabc` | pre-release `4-gabc` of `1.2.3` | below `1.2.3` |
  | `1.0.0-SNAP SHOT`, `1.0-`, `7_beta` (project version only) | unknown qualifier, cut: `1.0.0`, `1.0`, `7` | equal to `1.0.0`, `1.0`, `7` |
  | `unspecified` | no version | as project version: warning `GB0502`, `until` not checked; as `until`: `GB0103` |

  `until = "6.4.0"` therefore also applies to a `6.4.0.Final` project; choosing the version is up to you.
- `testPackages`, `testClasses`, `denyTestPackages`, `denyTestClasses`, `allow`, `deny`: see
  [test access](#test-access).
- `@GlassBoxAudit(risk, ticket)` has `SOURCE` retention, so no class file carries it. The javac plugin and the
  IDEs read it from the source, only when the policy lists `requiredAudit`: then every `@GlassBox` element needs its own `@GlassBoxAudit` with
  a `risk` above `UNRATED` and/or a non-blank `ticket`, else `GB0108`. Without `requiredAudit` the audit stays
  optional and unevaluated.

## Nested types

javac takes a member type's access from the `InnerClasses` attribute (JVMS §4.7.6), not from the nested
class's `access_flags`, and that attribute is repeated in the outer class, the nested class, its siblings and
every class referring to it. `ClassRewriter` widens the entry in every class file of the output. The nested
class's own flags get `ACC_PUBLIC` for `PUBLIC` and `PROTECTED` (as javac writes protected member classes).
`NestHost` and `NestMembers` (JEP 181) are not touched. A nested type is reachable only where its enclosing
types are: public `Inner` in package-private `Outer` serves same-package tests only.

## Modules

Widened flags do not cross a module boundary (JEP 261): a public member of an unexported package stays
inaccessible to other modules.

- Whitebox tests without their own `module-info`: Gradle runs them on the class path, Maven Surefire patches
  them into the main module (`--patch-module`). Only the access flags matter.
- Blackbox test modules read the main module like any other. For them the copy's `module-info.class` (also
  under `META-INF/versions/<n>/`) exports every package holding an opened element; a qualified export of such a
  package becomes unqualified, nothing else changes. Descriptors of named library modules opened with
  `@GlassBoxFor` get the same treatment. The published descriptor is the compiler's.

## Compile-time constants

A `static final` primitive or `String` field with a constant initializer is a constant variable (JLS §4.12.4);
javac inlines its value at every use (JLS §13.1). Opening it lets a test name the field; no read reaches the
opened class at runtime, and no behaviour changes.

## Dispatch

Since Java 11 (class file 55, JEP 181) javac compiles calls to private instance methods, including `this.m()`
and `this::m`, to `invokevirtual` (`invokeinterface` in interfaces). JVMS §5.4.6 selects a private method
without overriding; once `ACC_PRIVATE` is gone, overriding (JVMS §5.4.5) applies and a subclass method with the
same name and descriptor takes over existing calls, in the test copy only. `DispatchAnalyzer` checks every
opened non-static method that was `private` or package-private, over the copy and the classpath (`GB0301`,
`GB0305`):

| Case | Before | After |
|---|---|---|
| `private m()` in `A`; subclass declares instance `m()`; virtual call sites exist | `A.m` | subclass `m` (`GB0301`) |
| `final m()` in `A`, `private`, or package-private with the subclass in another package; subclass declares instance `m()` it overrides once opened; with or without call sites | subclass loads | `IncompatibleClassChangeError`: the JVM refuses to load the subclass (`GB0305`) |
| package-private `m()` in `A`; subclass in another package declares `m()` | no override | override |
| subclass inherits `default m()` from an interface `A` does not implement | `I.m` | `A.m` |
| private `m()` in interface `I`; implementer declares or inherits `m()` | `I.m` | implementer's `m` |
| private `m()` in interface `I`; implementer inherits `default m()` from unrelated `J` | `I.m` | conflict |

Call sites are `invokevirtual`/`invokeinterface` instructions and `REF_invokeVirtual`/`REF_invokeInterface`
handles in `invokedynamic` bootstrap arguments and `ldc`, on the opened class, a subclass, or a superclass up to
the highest one whose method the opened method overrides once opened (JVMS §5.4.5, transitively). Class files for Java 10 and older call private
methods with `invokespecial`, so nothing is reported, except an overridden `final` method (`GB0305`), which
fails at class loading regardless of calls. Protected methods, static methods and constructors are
not checked. The javac plugin also reports `GB0301` for a test class declaring a method with the signature of
an opened method it could not override before; for a `final` method, widening it makes the override visible to
javac itself, which already rejects it with its own "overridden method is final" error. Accept a genuine
dispatch change with `accept = GlassBox.OVERRIDE` and a reason (`GB0110` without one, `GB0104` with
`allowAccept = false`); `GB0305` has no such escape, because accepting it cannot stop the JVM from refusing to
load the subclass.

## Frameworks

`GB0302`: an opened element or its declaring class carries an annotation whose binary name starts with one of
`frameworkPackages` ([configuration](configuration.md)). Proxies intercept public methods (`@Transactional`,
`@Cacheable`, `@Async`), serializers pick up public fields, reflection returns more members. Defaults:
`org.springframework.`, `jakarta.persistence.`, `javax.persistence.`, `jakarta.transaction.`,
`javax.transaction.`, `jakarta.ejb.`, `jakarta.json.bind.`, `com.fasterxml.jackson.`, `tools.jackson.`,
`io.micronaut.`, `io.quarkus.`, `jakarta.enterprise.`, `jakarta.inject.`, `javax.inject.`. Accept one case
with `accept = GlassBox.FRAMEWORK` and a reason.

## Quarkus tests

Quarkus test extensions load the application classes themselves from the compiler output, not from the opened
copies on the test classpath. A class annotated with `io.quarkus.test.junit.QuarkusTest`,
`io.quarkus.test.junit.QuarkusIntegrationTest` or `io.quarkus.test.junit.main.QuarkusMainTest` or `io.quarkus.test.component.QuarkusComponentTest` (also its subclasses, classes with a custom annotation meta-annotated with one of them, and nested
classes, lambdas and anonymous classes) therefore cannot use opened members in 2.0.0; the javac plugin reports
`GB0213` at each such access. Plain JUnit tests in the same project work.

The check looks only at the accessing class, its enclosing classes, their superclasses and meta-annotations. An access
in a plain base class that a Quarkus test extends (`abstract class PricingBase` with the access,
`@QuarkusTest class PriceIT extends PricingBase`), or in a plain helper class that a Quarkus test calls, is not
detected and still fails at runtime with `IllegalAccessError`. Keep opened-member access out of base classes and
helpers used by Quarkus tests; put it in plain JUnit tests. A component test that is registered only through a
`@RegisterExtension QuarkusComponentTestExtension` field, without the annotation, is not detected either.

## Mockito

No integration. `GlassBox` only widens visibility; Mockito sees an ordinary public method. The default inline
mock maker (Mockito 5) rewrites the mocked class's own method bodies, so a stub also applies to internal
calls, regardless of class-file version. The subclass mock maker (`mockito-subclass`, used on Android)
generates a real subclass instead: for class files of Java 11 and newer, where `this.m()` already compiles to
`invokevirtual` (see [dispatch](#dispatch)), that subclass intercepts internal calls too; for class files of
Java 10 and older, where self-calls stay `invokespecial`, a stub does not apply to them. A spy is a real
instance: `when(spy.formerlyPrivate())` runs the real method before stubbing it, which throws a
`NullPointerException` with argument matchers; stub it with `doReturn(...).when(spy).formerlyPrivate()`
instead. Runtime-generated mock classes are outside `GB0301` and `GB0305`.

## Test access

The javac plugin narrows the widened flags again while the tests compile, reporting at the source line. Only
accesses that compile solely because of the opening are checked.

- Kinds: `read`, `write` (`x += 1`, `x++` are both), `call`, `reference` (method references, type names),
  `new` (also `super(...)`, `this(...)`), `extend`.
- An opened type is checked as `reference` also where its name is not written: as the type a member is
  selected from, like javac decides access (`client.session().close()`, `client.session()::close`, a member
  reached through `import static ...Session.create`). A member selected from a type that was accessible, such
  as a public subclass, is not.
- Rules match the top-level class around the access: nested, local and anonymous classes and lambdas of
  `FooTest` count as `FooTest`. Package patterns match its package, class patterns its simple name; full
  match, deny wins, empty lists allow all. Element rules only narrow the project rules.
- Placeholders, substituted as quoted literals: `{package}`, `{class}` (declaring type), `{outer}` (outermost
  type), `{fqcn}`, `{member}`, `{module}` (Gradle project name, Maven `artifactId`). `"{outer}Test"` allows only
  the type's own test. Each value is one group, so `{class}+` repeats the whole name and an empty value (the
  unnamed package, no module name) still matches.

Violations: `GB0201`, `GB0202`, `GB0206`. With `javacPlugin = false` nothing is checked and every test of the
suite sees every opened element.

## `@GlassBoxFor`

`@GlassBoxFor` (`glassbox-api`, test scope) opens classes of dependencies and other projects of the build for
the declaring test class.

```java
class PaymentClientTest {
    @GlassBoxFor(methods = {"setEndpoint", "reset.*"}, fields = "retryCount", reason = "retry logic")
    PaymentClient client = new PaymentClient(config);
}

@GlassBoxFor(typeName = "com.acme.sdk.Client$Session", reason = "sessions are created by the server")   // on a class, type or typeName is required (GB0103)
class SessionTest { ... }
```

- On a field, parameter or local variable the declared type is opened; on the test class `type` or
  `typeName`. Repeatable.
- `methods`, `fields`, `types` (direct nested types) and `constructors` (parameter lists such as
  `"\\(java\\.lang\\.String\\)"`) are full-match regexes; none given opens all declared members and nested
  types. A `constructors` pattern is matched against the source parameter list: erased, fully qualified source
  names, separated by a comma and a space, in parentheses. The enclosing instance javac adds as the first
  parameter of an inner (non-static) member class's constructor is not part of it, and a varargs parameter is
  written as an array: `Client.Session(String id)` is `"\\(java\\.lang\\.String\\)"`, `Batch(int size,
  String... items)` is `"\\(int, java\\.lang\\.String\\[\\]\\)"`. The build, the javac plugin and the IDEs
  match and write this one form. No match is `GB0203`, superclass-only match `GB0207`; `inherited = true` adds
  superclasses from the same classpath entry. The type and its enclosing types are opened as well.
- `reason` is required, non-blank (`GB0112`). `visibility`, `allow`/`deny`, `accept` as for `@GlassBox`, as enums.
- Not openable (`GB0204`): annotation types, local or anonymous classes, JDK classes, project or test classes,
  `var`, primitives, arrays.
- Known limit: if two classpath entries contain the same class that a `@GlassBoxFor` opens (two versions of a
  library, or a class directory and a jar of another project), both entries are copied and opened, but the
  files under `opened/` and `original/` are kept per class path, so the later copy wins there and the leak
  verification compares with that one.

Build steps:

1. `glassboxScan<Suite>` / `glassbox:transform` parses the test sources without compiling and resolves type
   names like javac: member types of the classes around the declaration (also those inherited from a type they
   directly extend or implement), top-level types of the same file, single-type imports, static imports of member types, same package, on-demand imports, `java.lang`, qualified
   names. Hence values must be literals (`GB0205`); unreadable declarations are left to the javac plugin. A
   name the scan resolves differently from javac (for example a member type inherited from further up) is
   caught there: a declaration that would open something of a library class, while nothing of that class is
   opened for its test class, is `GB0204`; write the name fully qualified or import it by name. Static imports of member types (`import static a.Outer.Inner;`, `import static a.Outer.*;`) are resolved. A type only visible through a Java 25 `import module` cannot be resolved before the tests compile; the javac plugin reports it as `GB0204` and asks for an import by name.
2. `glassboxLibraries<Suite>` / `glassbox:transform` copies each classpath entry holding a declared type as a
   whole (jar to jar, directory to directory), changing only access flags (and marking every opened class with an invisible `GlassBoxOpened` annotation). Signature files and `*-Digest`
   manifest attributes are removed (`GB0304`), so code verifying its own signature fails in tests. The file
   name stays; an automatic module keeps its name. `GB0301`, `GB0302` and `GB0305` run over the copy plus the
   project's classes.
3. The suite's tasks use the copies. One copy serves the suite, so it holds the union of all declarations; a
   conflict is accepted only if every declaration accepts it. The javac plugin allows an element only to the
   declaring class, classes nested in it and subclasses (`GB0201`), with that declaration's access kinds
   (`GB0206`), under the project `access` rules (`GB0202`).

## Coverage

JaCoCo identifies a class by the CRC-64 checksum of its bytes, so the agent records the tests against the ids of
the opened classes. Right after the tests ran, GlassBox replaces each opened id in the execution data by the id
of the original class: opening changes no code, so JaCoCo inserts the same probes into both, and the translated
data is the data the tests would have recorded on the original classes. Every consumer then reads the compiler
output: `jacoco:report`, `report-aggregate`, `jacoco<Suite>Report`, `jacoco-report-aggregation`, custom
`JacocoReport` tasks, Sonar and IDEs that import the file. Opened `@GlassBoxFor` classes are translated as well.

- Maven: after `maven-surefire-plugin:test` and `maven-failsafe-plugin:integration-test`, the `destfile` of every
  JaCoCo agent (a `-javaagent:` jar named `*jacoco*`) in the project and user properties and the execution's
  `argLine`; `jacoco:prepare-agent` and `prepare-agent-integration` put it there under any `propertyName`. A
  relative `destfile` is resolved against the project directory.
- Gradle: the `destinationFile` of each configured suite's test task, as the task's last action; a test task
  restored from the build cache holds translated data already.

The file is rewritten only if it holds an opened id; translated data stays as it is, so appending agents and
repeated runs are safe. Headers, sessions and dumps stay in place; within one dump, a class recorded under both ids
is merged (a probe is executed if it is in either). GlassBox reads execution data format `0x1007`, the only format
of JaCoCo 0.7.5 and later; another format version, an unknown block type or a class whose two ids carry different
probe counts fails the build and leaves the file untouched.

Limits: data that a JVM writes after the run ended (a process the tests started and left running, a `dump`
over TCP, `output=tcpserver`) is not translated. On Gradle a failing test task stops before its last action, so
a report built anyway (`--continue`) shows the classes opened in that run as not covered; Maven translates after
failed tests too.

## Class-file versions

The bundled ASM handles major versions up to 72 (Java 28). A newer class file is `GB0303`; no output is
written. A newer or malformed class file of a library is skipped with a `GB0303` warning, for example an
unrelated `META-INF/versions/<N>/` class; only the class that a `@GlassBoxFor` opens fails the build.
