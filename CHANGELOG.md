# Changelog

All notable changes are documented here. The project follows [Semantic Versioning](https://semver.org).
From 1.0.0 on, semantic-release writes the entries from the commit messages ([RELEASE.md](RELEASE.md)).
The exact heading format of those entries comes from the pinned release image's changelog plugin
config (`CONFIG_FILE` in `.github/workflows/semantic-release.yml`), which is not checked into this
repository; this initial section predates that and is written by hand.

## Initial feature set

### Added

- `@GlassBox` opens classes, records, enums, nested types, fields, methods and constructors for tests;
  `visibility`, `all`/`fields`/`methods`/`constructors`/`types`, access rules, `until`, `accept`.
- `@GlassBoxAudit` with source retention for risk levels and ticket ids.
- Rule engine with stable rule ids (`GB0101` …), full-match regular expressions with placeholders and a JSON policy.
- Bytecode transformer: two passes, `InnerClasses` entries in every class file, untouched classes copied byte for
  byte, no frame recomputation, parallel and deterministic.
- Dispatch analysis (`GB0301`): overriding subclasses, cross-package overrides, default-method shadowing, method
  references; no false alarm for pre-Java-11 class files.
- Framework analysis (`GB0302`) for Spring, Jakarta, Jackson, Micronaut, Quarkus, CDI.
- javac plugin reporting declaration problems at the source line, and checking every access of test code to an
  opened element against the project rules, the element's rules and the allowed access kinds (`GB0202`,
  `GB0206`).
- `@GlassBoxFor` for classes of dependencies and other modules: a source scan collects the declarations before
  the tests compile, the declared classes are opened in copies of their jars and class directories (signatures
  removed, `GB0304`), and the javac plugin lets only the declaring test class, its nested classes, lambdas and
  subclasses use them (`GB0201`). Pattern and type problems are reported as `GB0203`, `GB0204`, `GB0205` and
  `GB0207`; test methods that would override an opened private method as `GB0301`.
- Gradle plugin: `glassboxPolicy`, `glassboxClasses`, `glassboxScan<Suite>`, `glassboxLibraries<Suite>`,
  `verifyGlassBoxNoLeak`; configured suites only;
  configuration cache, build cache relocation, up-to-date checks; JaCoCo integration.
- Maven plugin for Maven 3.9 and Maven 4: `policy`, `transform`, `verify`; build extension switching the output
  directory and the opened dependency copies per mojo execution; javac plugin injection; JaCoCo integration.
- IntelliJ IDEA plugin (2025.2+): removes access errors in test sources where `@GlassBox` or `@GlassBoxFor` and
  the project rules allow the access, using the same rule engine as the build; quick fixes that open a member,
  the reflection rewrite (intention and inspection), completion of opened members, gutter icons, and the
  declaration checks of the build as inspections.
- JDT agent for Eclipse and VS Code: extends the visibility checks of the Eclipse compiler with `@GlassBox` and
  `@GlassBoxFor` for test sources.
- Eclipse plugin: quick fixes and the reflection rewrite (quick assist), and the agent setup in `eclipse.ini`;
  tested in a headless Eclipse.
- VS Code extension: adds the agent to the Java language server and offers the quick fixes and the reflection
  rewrite as code actions, computed by a bundle inside the language server; tested against the real language
  server.
- javac agent for NetBeans and other javac based editors, and a NetBeans plugin with hints, fixes, the reflection
  rewrite and the agent setup.
- Native editor support in every IDE: completion offers opened members in test code, declaration checks with rule
  ids while typing, opened members marked with their uses in tests (IntelliJ gutter icons, Eclipse code minings and
  info marks, VS Code CodeLens, NetBeans glyphs in the margin), Find References reaches uses in tests, quick fixes
  for private interface methods.
- VS Code asks before adding the agent, for all projects or one workspace; NetBeans computes fixes when they are
  applied; Eclipse installs from an update site (p2 repository with the category GlassBox).
- Interfaces, annotation types and private interface methods can be opened; the dispatch analysis covers
  implementing classes and conflicting default methods (`GB0301`).
- `unseal = true` lets tests extend sealed classes and implement sealed interfaces; the published class stays
  sealed. Supported by the build and by all IDE plugins.
- JPMS: the test copy of `module-info` exports the packages with opened elements, for blackbox test modules.
- `GB0212`: the test API (`@GlassBoxFor`, `com.macstab.glassbox.api`) is for test code only, and neither it
  nor GlassBox's engine (`glassbox-core`, `glassbox-javac`, `glassbox-rules`) may be on the runtime classpath of
  the main code or in a produced archive: the build refuses it.
- Leak verification of every produced archive, including Spring Boot jars and repackaged copies.
- Examples for Gradle (basic, multi-module, JPMS, `@GlassBoxFor`) and Maven (basic, JPMS) with golden
  release tests.
- Tests on JDK 17, 21, 25, 27 and early access; Gradle 8.13, 8.14, 9.x; Maven 3.9.16 and 4.0.0-rc-7.
