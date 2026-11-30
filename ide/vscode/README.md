# GlassBox for VS Code

GlassBox support for *Language Support for Java by Red Hat*.

- **No false access errors in tests.** On activation the extension asks whether to add the GlassBox JDT agent to
  the Java language server, *for all projects* (user settings) or *for this workspace only* (workspace
  settings), as `-javaagent:<extension>/agent/glassbox-jdt.jar` in `java.jdt.ls.vmargs`, and offers to reload
  the window. *Never* stops asking; *GlassBox: Add the agent to the Java language server* asks again. After an
  update of the extension it moves its agent in the same settings without asking. Test code then uses members opened by `@GlassBox` and `@GlassBoxFor` without
  errors, exactly where the GlassBox build allows it; main code keeps every access error.
- **Quick fixes** on *"… is not visible"* in test sources: *Open 'Calc.state' for tests with @GlassBox* annotates
  the member in the main code; for a library class, *Open 'Client.reset()' for this test class with
  @GlassBoxFor* declares the access in the test.
- **Refactoring: reflection to plain Java.** On reflective access in a test (`getDeclaredField`,
  `setAccessible`, Spring `ReflectionTestUtils`, PowerMock `Whitebox`, Commons `FieldUtils`/`MethodUtils`), the
  *Refactor…* menu (Ctrl+.) rewrites it into a plain field access, method call or constructor call and opens the
  targets.

The fixes run inside the language server (`server/com.macstab.glassbox.jdtls.jar`, contributed through
`javaExtensions`), so they see the same project model as the compiler. Test sources are the folders that
Gradle (Buildship) or Maven (m2e) mark as test sources.

*GlassBox: Remove the agent from the Java language server* undoes the setting. Run tests with Gradle or Maven.
Details, limits and troubleshooting: [docs/ide.md](https://github.com/macstab/glassbox/blob/main/docs/ide.md).
