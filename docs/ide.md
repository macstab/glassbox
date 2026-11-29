# IDEs

IDEs check access on the **source code**, not on the opened classes. Without a GlassBox plugin they show errors
such as *"applyDiscount(BigDecimal) has private access in PriceCalculator"* for every use of an opened member in a
test, although the build compiles and runs the tests.

## IntelliJ IDEA

**Install the GlassBox plugin** (IntelliJ IDEA 2025.2 or newer): *Settings → Plugins → ⚙ → Install Plugin from
Disk…* and choose `glassbox-intellij-<version>.zip` (built with `./gradlew -p ide/intellij buildPlugin`).

The plugin removes the access errors exactly where the GlassBox build allows the access, with the same rule engine:

- only in **test sources**; main code keeps every access error,
- `@GlassBox`: the element's `visibility`, its `testClasses`/`testPackages` rules and its `allow`/`deny` access
  kinds, and type-level selections (`all`, `fields`, `methods`, `constructors`),
- `@GlassBoxFor`: declarations on fields, parameters, local variables and the test class (`type`, `typeName`,
  container); the declaring class, its nested, local and anonymous classes, lambdas and subclasses; the patterns,
  `inherited`, `visibility` and `allow`/`deny`,
- the project's `access` rules, read from `build/glassbox/policy.json` or `target/glassbox/policy.json` once the
  build has written it.

Everything else stays an error, so the editor shows what the build will report. Code completion does not offer
opened members yet; type them, or complete after the first build.

**Build and run with Gradle or Maven.** IntelliJ's own compiler does not open classes:

- Gradle projects: *Settings → Build, Execution, Deployment → Build Tools → Gradle*: *Build and run using* and
  *Run tests using* **Gradle** (the default for Gradle projects).
- Maven projects: *Settings → Build, Execution, Deployment → Build Tools → Maven → Runner*: enable **Delegate IDE
  build/run actions to Maven**.

## Eclipse and VS Code

Eclipse and VS Code (through the Eclipse JDT language server) use the Eclipse compiler. The **GlassBox JDT agent**
(`glassbox-jdt-<version>.jar`, built with `./gradlew :glassbox-jdt:shadowJar` into `ide/jdt/build/libs`) teaches
it the GlassBox rules. Add it to the JVM of the IDE:

**Eclipse** (2025-03 or newer): in `eclipse.ini`, below `-vmargs`:

```
-javaagent:/path/to/glassbox-jdt-0.1.0.jar
```

**VS Code** with the *Language Support for Java by Red Hat* extension: install the GlassBox extension
(`glassbox-<version>.vsix`, built with `npm run package` in `ide/vscode` after `./gradlew :glassbox-jdt:shadowJar`;
*Extensions → … → Install from VSIX…*). It adds its bundled agent to `java.jdt.ls.vmargs` and offers to reload the
window; the command *GlassBox: Remove the agent from the Java language server* undoes it. Without the extension,
add the agent yourself in `settings.json`, appended to the existing arguments:

```json
"java.jdt.ls.vmargs": "-XX:+UseParallelGC -Xmx2G -javaagent:/path/to/glassbox-jdt-0.1.0.jar"
```

Restart the IDE (VS Code: *Java: Clean Java Language Server Workspace*). The agent extends the compiler's
visibility checks: in **test sources**, members opened by `@GlassBox` and classes opened by `@GlassBoxFor` are
accessible, where the rules allow it. Main code and every other access keep their errors.

First version, compared to the IntelliJ plugin:

- Test code is recognized by its path: a source root below `src/` other than `src/main/` (Maven and Gradle
  layout).
- `@GlassBoxFor` is read from fields and from the test class (`type`, `typeName`, container), not from
  parameters and local variables.
- Access kinds (`allow`, `deny`) are left to the build; the editor may show fewer errors than the build.

Run the tests with Gradle or Maven (Buildship and the Gradle extension for VS Code run them through Gradle,
`mvn test`): the classes the IDE compiles itself are not opened. `-Dglassbox.debug=true` next to the agent prints
every decision to the IDE's log.
