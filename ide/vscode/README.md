![GlassBox: test private code directly](images/banner.png)

<p align="center">
  <a href="https://github.com/macstab/glassbox">GitHub</a> ·
  <a href="https://github.com/macstab/glassbox#setup-in-30-seconds">Getting started</a> ·
  <a href="https://github.com/macstab/glassbox/blob/main/docs/ide.md">IDE support</a> ·
  <a href="https://github.com/macstab/glassbox/blob/main/CHANGELOG.md">Changelog</a>
</p>

[GlassBox](https://github.com/macstab/glassbox) opens private members and types for tests only: the Gradle or
Maven plugin opens elements marked `@GlassBox` in a copy of the compiled classes that only the tests see; the
published jars stay unchanged. This extension makes the Java language server of *Language Support for Java by Red
Hat* accept those accesses in tests; main code keeps every access check.

## Features

- No access errors in tests where the build allows the access
  ([agent limits](https://github.com/macstab/glassbox/blob/main/docs/ide.md#agent-limits)).
- Quick fixes (Ctrl+.) on *"is not visible"*: *Open 'Calc.state' for tests with @GlassBox*, *... only for
  CalcTest with @GlassBox*, and *Open 'Client.reset()' for this test class with @GlassBoxFor* for libraries.
- A new declaration starts with an empty reason, `@GlassBox("")`, the caret between the quotes; `accept` is added
  only for a framework annotation, never `OVERRIDE` on its own.
- Completion inside `@GlassBox(...)`, `@GlassBoxFor(...)` and `@GlassBoxAudit(...)`: the conflicts for `accept`, the
  risks of an audit and, for `until = "`, the project version's release, next minor and next major.
- *Add @GlassBoxAudit* (Ctrl+.) on an opened element: `@GlassBoxAudit(risk = GlassBoxAudit.LOW, ticket = "")`, the
  caret in the ticket. Never added automatically.
- Completion of members not opened yet, marked *(not opened: choosing it opens it with @GlassBox)*.
- *Refactor... > Replace reflection with direct access*: `ReflectionTestUtils`, commons-lang3, `Whitebox` and
  `getDeclared*` / `setAccessible` become plain Java, and the targets are opened.
- *GlassBox: Find reflection usages* (Command Palette) lists every such place in the workspace's test code in the
  Problems view, each with the rewrite as its quick fix.
- CodeLens *Opened for tests by @GlassBox · N uses in tests* over every opened member.
- Declaration diagnostics with the build's rule ids (GB0101 to GB0212).

## Setup

Add GlassBox to the build ([Gradle or Maven](https://github.com/macstab/glassbox#setup-in-30-seconds)) and install
this extension. On first start it asks to add its agent to `java.jdt.ls.vmargs`, for all projects or this
workspace, and to reload the window. *GlassBox: Remove the agent from the Java language server* undoes it.

```java
@GlassBox("discount rules are tested in isolation")
private BigDecimal applyDiscount(BigDecimal price) { ... }

assertEquals(new BigDecimal("9.00"), calculator.applyDiscount(BigDecimal.TEN));   // in a test
```

Only the build plugins produce the opened classes. Tests run with Gradle or Maven use them; the Test Runner for Java
uses those of the last build (`./gradlew glassboxClasses` or `mvn process-classes`); when they are missing or older
than your code it warns and starts on the IDE's own classpath, where a test that uses an opened member fails.

Requires VS Code 1.90+, [Language Support for Java by Red Hat](https://marketplace.visualstudio.com/items?itemName=redhat.java),
and projects on Java 17+ built with Gradle 8.13+ or Maven 3.9+.

---

Created by [Christian Schnapka](https://www.linkedin.com/in/christian-schnapka/) ([GitHub](https://github.com/nolem)) · [Macstab GmbH](https://macstab.com) ·
Apache License 2.0
