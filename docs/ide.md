# IDEs

IDEs check access on the **source code**, not on the opened classes. Until the GlassBox IDE plugins are
available, they show errors such as *"applyDiscount(BigDecimal) has private access in PriceCalculator"* for every
use of an opened member in a test, although the build compiles and runs the tests.

## IntelliJ IDEA

1. **Build and run with Gradle or Maven.**
   - Gradle projects: *Settings → Build, Execution, Deployment → Build Tools → Gradle*: set *Build and run using*
     and *Run tests using* to **Gradle** (the default for Gradle projects).
   - Maven projects: *Settings → Build, Execution, Deployment → Build Tools → Maven → Runner*: enable **Delegate
     IDE build/run actions to Maven**.
2. The editor still highlights the accesses as errors. They are only highlighting; builds and test runs work.

The GlassBox IntelliJ plugin (release 0.1) suppresses these errors for opened members in test sources only and
offers them in code completion.

## Eclipse and VS Code

Eclipse and VS Code (through the Eclipse JDT language server) compile the tests themselves from source. Their
compiler reports the accesses as errors and does not run the tests. Run tests with Gradle or Maven from the
terminal or with the build-tool integration (Buildship test runs through Gradle, `mvn test`).

Support for both is planned; see the [roadmap](../README.md#roadmap).
