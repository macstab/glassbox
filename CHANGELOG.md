# Changelog

The project follows [Semantic Versioning](https://semver.org). semantic-release prepends an entry per release,
generated from the conventional commits ([RELEASE.md](RELEASE.md)); its changelog configuration is
`.releaserc-gradle.json` in the pinned release image (`CONFIG_FILE` in `.github/workflows/semantic-release.yml`).
The section below is written by hand and describes what the first release, 1.0.0, contains.

## Initial feature set

- `@GlassBox` for classes, records, enums, interfaces, annotation types, nested types, fields, methods and
  constructors, with `visibility`, `all`/`fields`/`methods`/`constructors`/`types`, `unseal`, access rules,
  `until` and `accept`; `@GlassBoxAudit`.
- Rule engine with stable rule ids (`GB0101` to `GB0602`), full-match regular expressions and a JSON policy.
- Bytecode transformer: access flags and `InnerClasses` entries, no frame recomputation, untouched classes
  copied byte for byte, parallel and deterministic.
- Dispatch analysis (`GB0301`) and framework analysis (`GB0302`) for Spring, Jakarta, Jackson, Micronaut, Quarkus
  and CDI.
- javac plugin: declaration checks and per-access checks of test code at the source line.
- `@GlassBoxFor` for classes of dependencies and other modules, opened in test-only copies of their jars and class
  directories (`GB0201`, `GB0203`, `GB0204`, `GB0205`, `GB0207`, `GB0304`).
- `GB0212`: the test API and the engine must stay off the main runtime classpath and out of produced archives.
- Gradle plugin (`com.macstab.glassbox`) and Maven plugin (`policy`, `transform`, `verify`, build extension) with
  leak verification of every produced archive, JaCoCo integration and JPMS support.
- IDE plugins for IntelliJ IDEA 2025.2+, Eclipse, VS Code and NetBeans: access errors removed where the build
  allows the access, completion, quick fixes, reflection rewrite, markers for opened members.
- Examples for Gradle and Maven with golden release tests; CI on JDK 17, 21, 25, 27 and early access, Gradle
  8.13, 8.14.8 and 9.9.3, Maven 3.9.16 and 4.0.0-rc-7.
