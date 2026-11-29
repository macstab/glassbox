# Changelog

All notable changes are documented here. The project follows [Semantic Versioning](https://semver.org).

## [Unreleased] – 0.1.0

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
- javac plugin reporting declaration problems at the source line.
- Gradle plugin: `glassboxPolicy`, `glassboxClasses`, `verifyGlassBoxNoLeak`; configured suites only;
  configuration cache, build cache relocation, up-to-date checks; JaCoCo integration.
- Maven plugin for Maven 3.9 and Maven 4: `policy`, `transform`, `verify`; build extension switching the output
  directory per mojo execution; javac plugin injection; JaCoCo integration.
- Leak verification of every produced archive, including Spring Boot jars and repackaged copies.
- Examples for Gradle (basic, multi-module, JPMS) and Maven (basic, JPMS) with golden release tests.
- Tests on JDK 17, 21, 25, 27 and early access; Gradle 8.13, 8.14, 9.x; Maven 3.9.16 and 4.0.0-rc-7.
