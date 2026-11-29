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
| Already visible enough | no change, warning `GB0102` |

### Not supported

| Element | Diagnostic | Reason |
|---|---|---|
| Interface, annotation type | `GB0101` | their members follow fixed language rules |
| Members of interfaces | `GB0101` | a public non-abstract interface method is a `default` method |
| Enum constructor | `GB0101` | the JVM forbids creating enums |
| Local and anonymous classes | `GB0101` | they cannot be named from a test |
| Synthetic members, bridges, `lambda$…`, `<clinit>` | never touched | compiler internals |
| `module-info`, `package-info` | copied unchanged | |

## Attributes

```java
@GlassBox(
    value = "why tests need it",          // reason, shown in the report
    visibility = GlassBox.PACKAGE,         // PACKAGE, PROTECTED or PUBLIC (default)
    all = true,                            // on a type: also fields, methods, constructors, nested types
    accept = GlassBox.OVERRIDE)            // accept a conflict for this element (needs a reason)
```

- **`visibility`** only goes up. `PACKAGE` lets only tests in the same package use the element; javac enforces
  it. A top-level type cannot be `PROTECTED`.
- **`all`, `fields`, `methods`, `constructors`, `types`** apply to types only and do not recurse into nested
  types. A member's own `@GlassBox` takes precedence over the type-level selection.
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
its siblings and every class that refers to it. `NestHost`, `NestMembers` and `PermittedSubclasses` stay
unchanged.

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

## Mockito

Opened methods become visible to mocks and spies. A spy behaves the same; `verify` sees the additional calls, and
`when(spy.formerlyPrivate())` becomes possible.

## Compile-time constants

`static final` primitives and strings are inlined by javac. Opening them lets tests refer to them by name; it does
not change any behaviour.

## Class-file versions

GlassBox reads and writes class files up to major version 72 (Java 28). A newer class file fails the build with
`GB0303`, naming the version and the supported maximum; no output is written.
