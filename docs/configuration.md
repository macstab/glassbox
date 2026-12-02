# Configuration

Gradle and Maven share the same options and the same validation. Every pattern is a regular expression that must
match the **whole** name. Use `(?i)` for case-insensitive patterns.

## Gradle

```kotlin
glassbox {
    // Test suites (source set and test task of the same name) that see the opened classes.
    suites = listOf("test", "integrationTest")      // default: listOf("test")

    // Types that must never be opened, by source name (com.acme.Outer.Inner).
    targets { deny(".*\\.api\\..*", ".*\\.security\\..*") }

    // Members that must never be opened: by name, and fields by type.
    members {
        deny("(?i).*(password|secret|token|privateKey).*")
        denyTypes("char\\[\\]", "javax\\.crypto\\..*")
    }

    // Which test classes may use opened elements, by simple name and package (see semantics.md#test-access).
    access {
        testClasses.add("{outer}Test")
        denyTestPackages.add(".*\\.legacy")
    }

    // Severity per rule id: none, info, warn, error. See rules.md.
    severity("GB0301", "warn")

    // Framework package prefixes; setting them replaces the defaults (see semantics.md).
    frameworkPackages = listOf("org.springframework.", "com.example.framework.")
    allowAccept = true                               // allow @GlassBox(accept = …)
    closeExpired = false                             // true: an expired `until` stops opening instead of only reporting it
    javacPlugin = true                               // compile-time checks
    failOnLeak = true                                // false logs GB0602 on every build
    allowGlassBoxInMain = false                      // true: GB0212 findings warn (also -P/env)
}
```

| Task | Phase | Description |
|---|---|---|
| `glassboxPolicy` | before compilation | writes `build/glassbox/policy.json` for the javac plugin and the transformation |
| `glassboxClasses` | after `compileJava` | writes `build/glassbox/classes/main`, `build/glassbox/reports/main.json` and the opened elements for the javac plugin, `build/glassbox/access/opened-main.json` |
| `glassboxScan<Suite>` | before `compile<Suite>Java` | collects the `@GlassBoxFor` declarations of the suite's sources into `build/glassbox/declarations/<suite>.json` |
| `glassboxLibraries<Suite>` | before `compile<Suite>Java` | opens the declared classes in copies of their jars and class directories below `build/glassbox/libraries/<suite>`; report in `build/glassbox/reports/<suite>-libraries.json` |
| `verifyGlassBoxNoLeak` | `check`, before every `publish*` | checks every archive the project produces; report in `build/glassbox/reports/leaks.json` |

Only the compile and test tasks of the configured suites are rewired: they see the opened main classes and the
opened library copies. With the `jacoco` plugin, `jacoco<Suite>Report`
and `jacoco<Suite>CoverageVerification` of those suites read the opened classes.

## Maven

```xml
<plugin>
  <groupId>com.macstab.glassbox</groupId>
  <artifactId>glassbox-maven-plugin</artifactId>
  <version>X.Y.Z</version>
  <extensions>true</extensions>
  <configuration>
    <denyTargets>
      <denyTarget>.*\.api\..*</denyTarget>
    </denyTargets>
    <denyMemberNames>
      <denyMemberName>(?i).*(password|secret|token).*</denyMemberName>
    </denyMemberNames>
    <denyMemberTypes>
      <denyMemberType>char\[\]</denyMemberType>
    </denyMemberTypes>
    <!-- Which test classes may use opened elements, by simple name and package (see semantics.md#test-access).
         Flat elements here, unlike Gradle's nested access { } block. -->
    <testPackages>
      <testPackage>com\.acme\.shop\..*</testPackage>
    </testPackages>
    <testClasses>
      <testClass>{outer}Test</testClass>
    </testClasses>
    <denyTestPackages>
      <denyTestPackage>.*\.legacy</denyTestPackage>
    </denyTestPackages>
    <denyTestClasses>
      <denyTestClass>.*Flaky</denyTestClass>
    </denyTestClasses>
    <severities>
      <GB0301>warn</GB0301>
    </severities>
    <!-- Setting it replaces the defaults (see semantics.md). -->
    <frameworkPackages>
      <frameworkPackage>org.springframework.</frameworkPackage>
    </frameworkPackages>
    <allowAccept>true</allowAccept>
    <!-- true: an expired `until` stops opening instead of only reporting it. -->
    <closeExpired>false</closeExpired>
    <javacPlugin>true</javacPlugin>
  </configuration>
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

`verify` also accepts `<additionalArtifacts>` (a list of `<additionalArtifact>` paths): further archives to check
that are not attached to the project, for example a standalone assembly.

| Goal | Default phase | Description |
|---|---|---|
| `glassbox:policy` | `initialize` | writes `target/glassbox/policy.json` |
| `glassbox:transform` | `process-classes` | writes `target/glassbox-classes` and `target/glassbox/report.json`; then collects the `@GlassBoxFor` declarations of the test sources and opens the declared classes in copies below `target/glassbox/libraries` (report `target/glassbox/libraries.json`) |
| `glassbox:verify` | `verify` | checks the main artifact and every attached archive; `-Dglassbox.failOnLeak=false` disables failing |

| Property | Description |
|---|---|
| `glassbox.skip` | skips all goals and disables the extension for the project (command line, project property or `<skip>`) |
| `glassbox.javacPlugin` | `false` keeps the javac plugin out of the compiler; read by the extension before any goal runs, so set it on the command line, as a project property or in the plugin-level `<configuration>`, not in an `<execution>` |
| `glassbox.openedClasses` | directory of the opened classes, default `${project.build.directory}/glassbox-classes` |
| `glassbox.failOnLeak` | `false` turns leaks into warnings and logs `GB0602` |
| `glassbox.allowGlassBoxInMain` | `true` allows GlassBox's test API and engine in the main code: the `GB0212` findings become warnings and every build warns that the check is off (also `GLASSBOX_ALLOW_GLASSBOX_IN_MAIN=true`) |

The extension (`<extensions>true</extensions>`) switches `project.build.outputDirectory` to the opened classes, and
the files of dependencies opened with `@GlassBoxFor` to their copies, only while these goals run, and restores
them immediately afterwards:
`maven-compiler-plugin:testCompile`, `maven-surefire-plugin:test`, `maven-failsafe-plugin:integration-test`,
`jacoco-maven-plugin:report`, `report-integration`, `check`. It also adds the javac plugin to every
`maven-compiler-plugin` execution: as an `annotationProcessorPaths` entry if you configure those, otherwise as a
`provided` dependency, which is not part of the installed or deployed POM.

## Policy file

Both build tools write the configuration as JSON (`"format": 1`). The javac plugin reads it with
`-Xplugin:GlassBox policy=<file URI>`, and the opened elements of the main classes and the libraries with
`access=<file URI>` while the tests compile. You do not need to write these files yourself.

The policy also names the build's test source directories (absolute, under `testSourceRoots`): Gradle writes the
source directories, every language, of the configured `suites`; Maven writes `project.getTestCompileSourceRoots()`.
This is the one rule every part of GlassBox uses to tell test code from main code.
