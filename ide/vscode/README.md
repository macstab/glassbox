![GlassBox: test private code directly](images/banner.png)

<p align="center">
  <a href="https://github.com/macstab/glassbox">GitHub</a> ·
  <a href="https://github.com/macstab/glassbox#setup-in-30-seconds">Getting started</a> ·
  <a href="https://github.com/macstab/glassbox/blob/main/docs/ide.md">IDE support</a> ·
  <a href="https://github.com/macstab/glassbox/blob/main/CHANGELOG.md">Changelog</a>
</p>

**Test private code directly — without reflection, and without changing what you ship.**

[GlassBox](https://github.com/macstab/glassbox) opens private fields, methods, constructors and types for your
tests only. You mark an element with `@GlassBox`; the Gradle or Maven plugin opens it in a copy of the compiled
classes that only the tests see. The published jars stay byte for byte unchanged, and the build fails if an opened
class ever leaks into them.

This extension makes VS Code (with *Language Support for Java by Red Hat*) understand that: tests use opened
members like any other member, while main code keeps every Java access check.

## Features

- **No false errors** — access to members opened with `@GlassBox` or `@GlassBoxFor` is accepted in tests,
  exactly where the build allows it, with the limits of the agent listed in
  [docs/ide.md](https://github.com/macstab/glassbox/blob/main/docs/ide.md#limits-of-the-agents-eclipse-vs-code-netbeans);
  main code stays strict.
- **Completion** of opened members in tests, and of the members not opened yet, last in the list and marked
  *(not opened: choosing it opens it with @GlassBox)*: choosing one inserts it and opens it.
- **Quick fixes** (`Ctrl+.`) on *"… is not visible"* in a test: *Open 'Calc.state' for tests with @GlassBox*, the
  narrower *Open 'Calc.state' only for CalcTest with @GlassBox*, and for a library class *Open 'Client.reset()' for
  this test class with @GlassBoxFor*. A new declaration starts with a reason to refine (*used directly by
  CalcTest*); a `@GlassBoxFor` on what looks like a secret gets `risk = Risk.HIGH`.
- **Reflection to plain Java** (*Refactor…*): Spring `ReflectionTestUtils`, commons-lang3 `FieldUtils` /
  `MethodUtils`, `Whitebox` and the JDK `getDeclared*` / `setAccessible` pattern become direct calls, and the
  targets are opened.
- **CodeLens** over every opened member: *Opened for tests by @GlassBox · N uses in tests*; a click shows them.
- **Declaration checks while you type**, with the rule ids of the build (GB0101…GB0212).

## Getting started

1. Add GlassBox to the build ([Gradle or Maven](https://github.com/macstab/glassbox#setup-in-30-seconds)).
2. Install this extension. On the first start it asks to add the GlassBox agent to the Java language server —
   for all projects or for this workspace — and to reload the window.
3. Annotate and test:

```java
@GlassBox("discount rules are tested in isolation")
private BigDecimal applyDiscount(BigDecimal price) { ... }

// in a test
assertEquals(new BigDecimal("9.00"), calculator.applyDiscount(BigDecimal.TEN));
```

Run the tests with Gradle or Maven: only the build plugins produce the opened classes the tests run against.
*GlassBox: Remove the agent from the Java language server* undoes the setup.

## Requirements

- VS Code 1.90 or newer with [Language Support for Java by Red Hat](https://marketplace.visualstudio.com/items?itemName=redhat.java)
- Projects on Java 17 or newer, built with Gradle 8.13+ or Maven 3.9+

## How it works

The Java language server compiles with the Eclipse compiler, which has no extension point for access decisions.
The GlassBox agent, started with the language server, adds exactly that decision; the fixes run inside the
language server, on the same project model as the compiler. Details and limits:
[docs/ide.md](https://github.com/macstab/glassbox/blob/main/docs/ide.md).

---

Created by [Christian Schnapka](https://www.linkedin.com/in/christian-schnapka/) ([GitHub](https://github.com/nolem)) · [Macstab GmbH](https://macstab.com) ·
Apache License 2.0
