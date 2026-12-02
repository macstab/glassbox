# Semantics

What GlassBox opens, how it does it, and why some elements are never opened.

## How it works

1. Your code is compiled normally. The main compilation is not changed; the javac plugin only reports.
2. GlassBox copies the compiled classes to a separate directory:
   - Gradle: `build/glassbox/classes/main`
   - Maven: `target/glassbox-classes`
3. In the copy, it widens the access flags of every annotated element. Nothing else changes: names,
   descriptors, generic signatures, annotations, code, constant pool and stack maps stay byte for byte the same.
   Classes without changes are copied byte for byte.
4. Test compilation and test execution see the copy instead of the original classes.

## Targets

| Element | Result |
|---|---|
| Top-level class (package-private) | `public` |
| Nested or inner class, any visibility | `public`; see [nested types](#nested-types) |
| Record | `public` |
| Record component | the backing field becomes `public`; the accessor is public already |
| Enum (top-level or nested) | `public` |
| Enum fields and methods | `public` |
| Field (instance or static, final or not) | `public`; `final` and `static` stay |
| Method (instance or static) | `public`; see [dispatch](#dispatch) |
| Constructor | `public` |
| Interface, annotation type (top-level or nested) | `public` |
| Private interface method (instance or static) | `public`; an instance method becomes a `default` method, see [dispatch](#dispatch) |
| Already visible enough | no change, warning `GB0102` (for example fields, abstract methods and member types of interfaces, which are public anyway) |

### Not supported

| Element | Diagnostic | Reason |
|---|---|---|
| Enum constructor | `GB0101` | the JVM forbids creating enums |
| Package-private or protected interface member | becomes `public` | the class file format allows interface members only `public` or `private` |
| Local and anonymous classes | `GB0101` | they cannot be named from a test |
| Synthetic members, bridges, `lambda$…`, `<clinit>` | never touched | compiler internals |
| `package-info` | copied unchanged | |
| `module-info` | the copy exports every package with an opened element to all modules (also packages exported only to some); the published descriptor stays unchanged | blackbox test modules read the module like any other |

## Attributes

```java
@GlassBox(
    value = "why tests need it",          // reason, shown in the report
    visibility = GlassBox.PACKAGE,         // PACKAGE, PROTECTED or PUBLIC (default)
    all = true,                            // on a type: also fields, methods, constructors, nested types
    unseal = true,                         // on a sealed type: tests may extend or implement it
    until = "2.0.0",                       // the declaration expires once the project reaches this version
    accept = GlassBox.OVERRIDE)            // accept a conflict for this element (needs a reason)
```

The full attribute list: `value`, `visibility`, `all`, `fields`, `methods`, `constructors`, `types`, `unseal`,
`testPackages`, `testClasses`, `denyTestPackages`, `denyTestClasses`, `allow`, `deny`, `until`, `accept`.

- **`visibility`** only goes up. `PACKAGE` lets only tests in the same package use the element; javac enforces
  it. A top-level type cannot be `PROTECTED`.
- **`all`, `fields`, `methods`, `constructors`, `types`** apply to types only and do not recurse into nested
  types. A member's own `@GlassBox` takes precedence over the type-level selection.
- **`unseal`** applies to sealed classes and interfaces: the test copy drops the `permits` list, so tests can
  extend the class or implement the interface; the published class stays sealed. Tests that `switch` over the
  type need a `default` branch, because it is not sealed for them. On a member, or on a type that is not
  sealed, it is an error (`GB0104`).
- **`testPackages`, `testClasses`, `denyTestPackages`, `denyTestClasses`, `allow`, `deny`** restrict which test
  classes may use the element, and with which access kinds; see [test access](#test-access).
- **`until`** is the project version from which the element must no longer be opened, for example `"2.0.0"`.
  Compared with semantic versioning (`2.0.0-SNAPSHOT` is lower than `2.0.0`); once the project version reaches
  it, the declaration is reported as expired (`GB0502`), and `closeExpired` stops opening it instead of only
  reporting it. (`@GlassBoxFor` has its own `until`, not supported yet; see [limits](#limits).)
- **Implicit constructors.** Opening a type does not open its implicit constructor (the default constructor of a
  class, the canonical constructor of a record). javac gives them the type's original visibility. Add
  `constructors = true`; the javac plugin points this out (`GB0111`).
- **Annotation attributes are strings, booleans and string arrays only.** The annotation is stored in your
  published class files; enum or `Class` attributes would make javac warn in projects that compile against your
  jar without GlassBox. Use the constants on `GlassBox`, for example `GlassBox.PACKAGE`.
- **`@GlassBoxAudit`** carries the risk level and ticket id. It has `SOURCE` retention, so it never reaches a
  class file.

## Nested types

javac takes the visibility of a nested type from the `InnerClasses` attribute, not from the nested class's own
flags. GlassBox widens the entry in **every** class file that contains one: the outer class, the nested class,
its siblings and every class that refers to it. `NestHost` and `NestMembers` stay unchanged, and so does
`PermittedSubclasses` unless the type is opened with `unseal = true`.

A nested type is only reachable where its enclosing types are. Opening `Outer.Inner` while `Outer` is
package-private lets only same-package tests use it.

## Dispatch

Since Java 11, javac compiles calls to private methods to `invokevirtual`, also `this.m()` inside the declaring
class and method references such as `this::m`. Once a private method is public, a subclass method with the same
name and descriptor overrides it, and existing calls in your main code dispatch to the subclass, in tests only.

GlassBox checks this across all classes and fails with `GB0301`:

| Case | Before | After opening |
|---|---|---|
| `private m()` in `A`, subclass `B` declares `m()`, calls exist | `A.m` runs | `B.m` runs |
| package-private `m()` in `A`, subclass in another package declares `m()` | no override | override |
| subclass inherits a `default m()` from an interface `A` does not implement | `I.m` runs | `A.m` runs |
| `protected` → `public` | virtual already | no change |
| private instance `m()` in interface `I`, an implementing class declares or inherits `m()` | `I.m` runs | the class's `m` runs |
| private instance `m()` in interface `I`, an implementing class also has a `default m()` from interface `J` | `I.m` runs | the two default methods conflict |

No conflict is reported when no existing call can change: the subclass method is private or static, the opened
method is static, there is no virtual call site, or the class files are older than Java 11 (`invokespecial`).

To accept a conflict: `@GlassBox(value = "reason", accept = GlassBox.OVERRIDE)`.

## Frameworks

If an opened element, or the class declaring it, carries an annotation from a known framework package, the build
fails with `GB0302`. Frameworks treat public members differently: proxies intercept public methods
(`@Transactional`, `@Cacheable`, `@Async`), serializers pick up public fields, reflection returns more members.

Default packages: `org.springframework`, `jakarta.persistence`, `javax.persistence`, `jakarta.transaction`,
`javax.transaction`, `jakarta.ejb`, `jakarta.json.bind`, `com.fasterxml.jackson`, `tools.jackson`,
`io.micronaut`, `io.quarkus`, `jakarta.enterprise`, `jakarta.inject`, `javax.inject`. Configurable; accept a
single case with `accept = GlassBox.FRAMEWORK`.

## Test access

Opening widens access flags, so for javac every opened element is as visible as requested. The javac plugin
narrows it again while the tests compile: it checks every access that only compiles because of the opening, at
the source line.

- The **accessing class** is the innermost class around the access. Lambdas belong to their class.
- The **project rules** (`access { testClasses, testPackages, denyTestClasses, denyTestPackages }`) and the rules
  of a `@GlassBox` (`testClasses`, `testPackages`, `denyTestClasses`, `denyTestPackages`, `allow`, `deny`) are
  matched against the **top-level** class around the access. Nested classes, local and anonymous classes and
  lambdas of `FooTest` count as `FooTest`.
- Accesses that the original visibility allows are not checked, for example a package-private field used by a
  test in the same package.
- Access kinds: `read` and `write` (fields; `x += 1` and `x++` are both), `call`, `reference` (method
  references, type names), `new` (constructors, `super(…)`), `extend`.
- **Placeholders** in `testPackages`, `testClasses`, `denyTestPackages` and `denyTestClasses` patterns (both the
  project rules and `@GlassBox`'s own): `{package}` the element's package, `{class}` its simple name, `{outer}`
  the simple name of its top-level (or directly enclosing) class, `{fqcn}` the fully qualified name, `{member}`
  the member name, `{module}` the module name. Substituted as quoted literals before the pattern compiles, so a
  value such as `com.acme` never acts as a wildcard; for example `"{outer}Test"` allows only a type's own test
  class.

Violations: `GB0201` (no declaration), `GB0202` (test class not allowed), `GB0206` (access kind not allowed).
Without the javac plugin (`javacPlugin = false`) these checks do not run; the opened elements are then visible to
all tests of the suite.

## Classes you cannot annotate: `@GlassBoxFor`

`@GlassBoxFor` opens members of classes from dependencies and from other projects of the build, including code
generated there, for the test class that declares it:

```java
class PaymentClientTest {
    @GlassBoxFor(methods = {"setEndpoint", "reset.*"}, fields = "retryCount", reason = "retry logic")
    PaymentClient client = new PaymentClient(config);

    @Test void retriesOnTimeout() {
        client.setEndpoint(server.url());        // private in the library
        assertThat(client.retryCount).isZero();
    }
}

@GlassBoxFor(typeName = "com.acme.sdk.Client$Session")   // on the class: static members, constructors, nested types
class SessionTest { … }
```

- **Where:** on a field, parameter or local variable (the declared type is opened), or on the test class with
  `type = X.class` or `typeName = "binary.Name"`. Repeatable.
- **What:** `methods`, `fields`, `types` (simple names of direct nested types) and `constructors` (parameter
  lists such as `"\\(java\\.lang\\.String\\)"`) are regular expressions that must match the whole name.
  Without any of them, all declared members and direct nested types are opened. The type itself and its
  enclosing types are opened too, so tests can name them. `inherited = true` also opens members of superclasses
  in the same jar, together with the superclasses.
- **How far:** `visibility = Visibility.PACKAGE | PROTECTED | PUBLIC` (default).
- **Access kinds:** `allow = {Access.READ}`, `deny = {Access.WRITE}` restrict what the declaring class may do.

### One copy, checked per test class

The classpath of a test suite holds each class once, so GlassBox opens the **union** of the declarations of all
test classes of the suite. Which test may use what is decided while the tests compile: a test class may use an
element opened by `@GlassBoxFor` only if it, one of its enclosing classes or one of their superclasses declared
it (`GB0201`). Nested classes, local and anonymous classes, lambdas and subclasses of the declaring class are
covered. The project rules can still exclude a subclass by name:

```kotlin
glassbox { access { denyTestClasses.add("Legacy.*") } }   // LegacyClientTest extends ClientTest: GB0202
```

### How it is built

1. Before the tests compile, `glassboxScan<Suite>` (Gradle) or the `transform` goal (Maven) parses all test
   sources of the suite, without compiling them, and collects the declarations. Type names are resolved like
   javac does it: types of the same file, single-type imports, the same package, on-demand imports, `java.lang`
   and fully qualified names.
2. `glassboxLibraries<Suite>` copies every classpath entry that contains a declared type, as a whole: a jar to a
   jar, a class directory to a directory. In the copy only the access flags of the opened elements change. Jar
   signatures are removed from the copy (`GB0304`), because a changed class no longer matches them; classes of
   multi-release jars below `META-INF/versions/` are opened as well.
3. The suite's compile and test tasks use the copies instead of the originals. A copy keeps the file name and
   the module descriptor of its original, so it takes the same place on the module path: a named module stays
   that module, an automatic module keeps the name derived from the file name. Nothing else sees them; the leak
   verification also covers the opened library classes.

Dispatch (`GB0301`) and framework conflicts (`GB0302`) are checked over the opened jar and the project's own
classes; test classes that declare a method with the signature of an opened private method are reported by the
javac plugin. `accept = Conflict.OVERRIDE` together with a `reason` accepts a conflict.

### Limits

- **Attribute values must be literals** (`GB0205`): the declarations are read before the tests compile, so
  constants from other classes cannot be resolved.
- **The declared type must be written out:** `var` (`GB0204`) cannot be resolved without compiling. Arrays,
  primitives, JDK classes and classes of the test code are rejected (`GB0204`).
- **Classes of the project itself** are opened with `@GlassBox`, not `@GlassBoxFor` (`GB0204`). Classes that
  are generated into the project's own main output cannot be opened yet.
- **Code that verifies the signature of its own jar** fails in tests, because the copy is unsigned.
- `mutable`, `until` and `unwrap` (proxy unwrapping) are not supported yet; `mutable` and `until` are rejected
  (`GB0103`), `unwrap` has no effect.

## Mockito

Opened methods become visible to mocks and spies. A spy behaves the same; `verify` sees the additional calls, and
`when(spy.formerlyPrivate())` becomes possible.

## Compile-time constants

`static final` primitives and strings are inlined by javac. Opening them lets tests refer to them by name; it does
not change any behaviour.

## Class-file versions

GlassBox reads and writes class files up to major version 72 (Java 28). A newer class file fails the build with
`GB0303`, naming the version and the supported maximum; no output is written.
