# Design decisions

Architecture decision records for the shipped code. The pre-implementation concept that preceded them is in git
history as `docs/design/concept.md` (last version: commit `3ff66d7`). Current behavior is specified in
[semantics.md](../semantics.md), [rules.md](../rules.md), [configuration.md](../configuration.md),
[release-safety.md](../release-safety.md) and [ide.md](../ide.md).

## Prior art

Context: tests need private members of their own classes and of libraries. Existing options: `@VisibleForTesting`
(Guava, AndroidX) or package-private members widen the production API itself; `ReflectionTestUtils`, jOOR and
Whitebox helpers use string names that break at runtime after a rename or upgrade and need `--add-opens` under
JPMS (JEP 403); Manifold `@Jailbreak` and dp4j generate reflection; Fabric access wideners, Forge access
transformers and Mixin change bytecode that runs in production.

Decision: build a tool that changes access flags only in a test copy and lets javac type-check every access.

## Compile-time widening of a separate class copy

Context: tests must call private members as plain Java, checked by the compiler.

Decision: `GlassBoxTransformer` (own classes) and `LibraryTransformer` (`@GlassBoxFor` copies) widen access
flags with ASM (`ClassRewriter`: `ClassReader` into `ClassWriter(reader, 0)`, no frame recomputation). Names,
descriptors, signatures and code stay unchanged; tests compile and run against the copy.

Consequences: no reflection, no `--add-opens`, no runtime agent; a rename breaks test compilation, not a test run.

Rejected: runtime reflection (untyped, fails late); a `-javaagent` on the test JVM (invisible to the compiler, so
the test source still fails to compile).

## Separate output directory and archive verification

Context: a widened class in a published jar changes the production API.

Decision: opened classes go to `build/glassbox/classes/main` or `target/glassbox-classes`, never into the
compiler output. Only the compile and test tasks of the configured suites see them; Maven switches
`project.build.outputDirectory` per mojo execution and restores it. `verifyGlassBoxNoLeak` and `glassbox:verify`
(`LeakVerifier`) read every produced archive and fail with `GB0601` on an opened class or a main-jar class that
differs from the compiler output.

Consequences: release safety is proven on every build, not assumed from wiring. Disabling the check takes
`failOnLeak = false` and logs `GB0602` on every build.

Rejected: widening in place and restoring afterwards (an aborted build leaves widened classes behind).

## javac plugin for diagnostics at the source line

Context: policy violations (`GB0201`, `GB0206`, `GB0212`) must show where the access is written.

Decision: `GlassBoxPlugin` implements `com.sun.source.util.Plugin`, registered as `GlassBox`, and checks trees
from a `TaskListener` on `ANALYZE` events. The build plugins add it with `-Xplugin:` and pass the policy and the
opened elements as `file:` URIs.

Consequences: errors carry file and line like any javac error; the main compilation output is byte-identical with
and without the plugin (tested).

Rejected: an annotation processor (no access to attributed method bodies); a post-compile bytecode check (no source
position).

## @GlassBoxFor for code you cannot annotate

Context: library classes and generated code cannot carry `@GlassBox`.

Decision: `@GlassBoxFor` on a test field, parameter, local variable or test class names the type and member
patterns. Declarations are collected by parsing test sources before compilation, so attribute values must be
literals (`GB0205`). The suite classpath holds each class once, so the union of all declarations is opened; the
javac plugin admits an access only from a class that, or whose enclosing class or superclass, declared it
(`GB0201`).

Consequences: each test class states its own dependencies on library internals.

Rejected: a build-wide list in `build.gradle.kts` or `pom.xml` (no per-test accountability).

## Dispatch and framework analysis fail the build

Context: since JDK 11 (JEP 181) javac compiles private calls to `invokevirtual`. A widened private `m()` in `A` is
then overridden by a subclass `m()`, and `this.m()` in `A` silently runs the subclass method. Framework proxies
intercept public methods; serializers pick up public fields.

Decision: `DispatchAnalyzer` reports `GB0301` and `FrameworkAnalyzer` reports `GB0302`, both `ERROR` by default,
over the opened classes and library copies; the javac plugin reports test classes that declare a method with
the signature of an opened private method. The framework package list is configurable (`frameworkPackages`).

Consequences: a test run never differs from production behavior without a written `accept` reason.

Rejected: warnings (the behavior change is silent at runtime).

## module-info widened in the test copy

Context: under JPMS a widened member in a non-exported package is still unreachable (JEP 261).

Decision: `ModuleExports` rewrites the copy's `module-info.class`, including `META-INF/versions/N/`, to export
every package with an opened element to all modules. The published descriptor is untouched; `LeakVerifier`
excludes `module-info.class` from byte identity because packaging tools add attributes.

Rejected: `--add-exports` on the test task (Gradle and Maven only, not every test runner or IDE).

## IDE strategy

Context: each IDE compiles with its own front end, and none offers one API to accept an access its compiler
rejects.

Decision: IntelliJ uses its extension points (`javaErrorFilter` with `GlassBoxErrorFilter`,
`java.errorFixProvider`, `useScopeEnlarger`). Eclipse and the VS Code Java language server run the ECJ agent
`glassbox-jdt`, which weaves `canBeSeenBy` and `SourceTypeBinding.isNestmateOf`. NetBeans and other in-process
javac editors run `glassbox-javac-agent`, which weaves `Resolve.isAccessible`, `Log.report` and
`Lower.needsProtectedAccess`. Quick fixes and
the reflection rewrite live once in `ide/jdt-fixes` on the JDT DOM, used by Eclipse, jdt.ls and NetBeans;
`ide/agent-core` holds policy caching, reflective lookups, `AccessShape` and `HookLoader` for both agents.

Rejected: one fix engine per IDE (three diverging copies of the same rules).

## Hook transport between class loaders

Context: the woven compiler classes live in an OSGi bundle, `jdk.compiler` or a NetBeans module class loader, none
of which delegates to the system class loader that loaded the agent.

Decision: `HookLoader` writes a static initializer that calls `Class.forName(hook, false,
ClassLoader.getSystemClassLoader()).getMethod("handles").invoke(null)` and stores the `MethodHandle[]` in
`glassbox$hooks`; on failure the field stays `null` and the compiler keeps its own answer. The agent sets only a
`String` marker (`com.macstab.glassbox.javac.hooks`, `com.macstab.glassbox.jdt.hooks`) as a system property.

Rejected: the handles as a system property value. NetBeans copies every system property as a `String`; the
array failed `DefaultPlatformImpl.create` with a `ClassCastException` (commit `0786ecc`).

## Per-package coverage floors

Context: one global coverage number hides a regression in a small package.

Decision: `coverageVerification` (root `build.gradle.kts`, run by `coverageCheck`) applies JaCoCo `LINE` and
`BRANCH` minimums per package from `packageCoverageFloors`, set to the measured value rounded down to 5%.

Consequences: a floor is raised only after `coverageReport` shows higher coverage. `coverageCheck` runs every
module's tests plus the TestKit, Eclipse and jdt.ls integration tests, so it is a separate CI step, not part
of `check`.
