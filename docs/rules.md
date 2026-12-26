# Rules

Source of truth: `com.macstab.glassbox.rules.RuleId`. Ids are stable and never reused. Severities: `none`
(dropped), `info` (javac note), `warn`, `error` (fails the build). Override per rule:

```kotlin
glassbox { severity("GB0301", "warn") }                        // Gradle
```

```xml
<severities><GB0301>warn</GB0301></severities>                 <!-- Maven -->
```

Values are case-insensitive; an unknown id or severity fails the configuration, and so does any severity
other than `error` for `GB0601`: the leak check is turned off only by `failOnLeak = false`, which logs `GB0602`.

Reported by: `J` javac plugin, at the source line; `T` main transformation (`glassboxClasses`,
`glassbox:transform`); `L` library transformation for `@GlassBoxFor` (`glassboxLibraries<Suite>`,
`glassbox:transform`), naming the declaration's file and line; `V` verification (`verifyGlassBoxNoLeak`,
`glassbox:verify`); `-` reserved, never reported.

`T` and `L` findings start with the absolute source path and line, as javac's do, so consoles and IDEs link
them: `/work/shop/src/main/java/com/acme/shop/PriceCalculator.java:16: [GB0301] element: message`. The line is
that of the `@GlassBox` that opens the element (its own, written simple or fully qualified, or that of the
nearest enclosing type whose `all`, `fields`, `methods`, `constructors` or `types` selection covers it; for a
multi-line annotation the line where it starts); an element no `@GlassBox` in the source opens is at its
declaration after its annotations and modifiers, and a member the source does not declare (an implicit
constructor) at its type. An `L` finding about a library class names the
`@GlassBoxFor` annotation in the test sources (the line where it starts), a `GB0301` also the declaration of
the conflicting subclass method. A source in
another language than Java is named without line; without the source, a finding names the element only. The
JSON reports carry the location as `file` and `line`; `line` is `0` when only the file is known (no line), and both are absent when there is no source. Leak findings (`V`) name the archive entry instead.

## Declarations

| Id | Default | By | Trigger | Fix |
|---|---|---|---|---|
| <a id="gb0101"></a>GB0101 | error | J T | Element cannot be opened: enum constructor, local or anonymous class, synthetic member. | Annotate a supported element ([targets](semantics.md#targets)). |
| <a id="gb0102"></a>GB0102 | warn | J T | Element already at least as visible as requested. | Remove `@GlassBox` or widen `visibility`. |
| <a id="gb0103"></a>GB0103 | error | J T L | Invalid value: `visibility`, access kind, `accept`, `until` (numeric segments separated by dots such as `2.0.0` or `2.0`, missing ones count as 0, with an optional `-pre-release` and `+build`, unlike the lenient project version, see [semantics](semantics.md)); top-level type opened `PROTECTED`; `@GlassBoxFor` on a test class without `type`/`typeName`. | Use the constants on `GlassBox` or the `glassbox-api` enums. Even if you lower this rule, an invalid value never widens: an invalid `visibility` is `PACKAGE`, an invalid access kind in `allow` or `deny` denies all kinds. |
| <a id="gb0104"></a>GB0104 | error | J T L | Invalid combination: `all`/`fields`/`methods`/`constructors`/`types` on a member; `unseal` on a member or non-sealed type; `accept` with `allowAccept = false`; such an `accept` is ignored, so it suppresses nothing even when this rule is lowered. | Move the selection to the type, or drop `accept`. |
| <a id="gb0105"></a>GB0105 | error | J T L | A pattern in the annotation does not compile. | Fix the regex; the message gives the index. Even if you lower this rule, an invalid pattern never widens: an invalid `methods`, `fields`, `constructors`, `types`, `testPackages` or `testClasses` pattern matches nothing, an invalid `denyTestPackages` or `denyTestClasses` pattern matches every test class. |
| <a id="gb0106"></a>GB0106 | error | J T L | Type matches `targets.deny` / `<denyTargets>`. | Do not open it, or change the policy. |
| <a id="gb0107"></a>GB0107 | error | J T L | Member name matches `members.deny`, or field type matches `members.denyTypes`. | Do not open it, or change the policy. |
| <a id="gb0108"></a>GB0108 | error | J | `requiredAudit` lists `risk` and the element carries no `@GlassBoxAudit` with a `risk` above `UNRATED`, or lists `ticket` and the `ticket` is missing or blank. One finding per `@GlassBox` element, naming what is missing. `@GlassBoxAudit` has `SOURCE` retention, so no class file carries it: the javac plugin and the IDE declaration checks (IntelliJ, Eclipse, VS Code, NetBeans) read it from the source and report at the `@GlassBox`; with `javacPlugin = false` the build checks nothing, the IDEs still do. The audit must sit on the annotated element itself; a type's audit does not cover members it selects with `all` etc. | `@GlassBoxAudit(risk = GlassBoxAudit.LOW, ticket = "PAY-812")` on the element; the IDE fix *Add @GlassBoxAudit* inserts it where the element has none. Lower the severity with `severities` to make it a warning. |
| <a id="gb0109"></a>GB0109 | error | - | Reserved: risk level above the allowed maximum. | |
| <a id="gb0110"></a>GB0110 | error | J T L | `accept` without a reason. | `@GlassBox(value = "why", accept = ...)`, `@GlassBoxFor(reason = "why", accept = ...)`; the IDE fix "Add missing GlassBox attributes" inserts the empty placeholder. |
| <a id="gb0111"></a>GB0111 | info | J | Type opened, implicit constructor keeps its visibility. | `constructors = true`. |
| <a id="gb0112"></a>GB0112 | error | J T L | The reason is missing or blank: `value` of `@GlassBox`, `reason` of `@GlassBoxFor` (always required; blank means only whitespace). With `accept` and no reason the finding is `GB0110` instead, never both; an `accept` the policy forbids (`GB0104`) is ignored, so then it is this rule. | `@GlassBox("why")`, `@GlassBoxFor(reason = "why")`; the IDE fix "Add missing GlassBox attributes" inserts empty placeholders. Lower the severity with `severities` to make it a warning. |
| <a id="gb0113"></a>GB0113 | error | J T | An attribute the policy requires is missing: `until` listed in `requiredAttributes` and missing or without a valid version. `@GlassBoxFor` has no `until` yet and is not checked for it. Separate from `GB0112`, so lowering the reason rule does not lower this one. | `@GlassBox(value = "why", until = "2.0.0")`; the IDE fix "Add missing GlassBox attributes" inserts empty placeholders. Lower the severity with `severities` to make it a warning. |

## Test access

| Id | Default | By | Trigger | Fix |
|---|---|---|---|---|
| <a id="gb0201"></a>GB0201 | error | J | Element opened by `@GlassBoxFor` used by a test class that neither declares it nor is nested in or a subclass of a declaring class; the message lists the declaring classes. | Declare `@GlassBoxFor` there or in a superclass. |
| <a id="gb0202"></a>GB0202 | error | J | Top-level test class not allowed by the project `access` rules or the `@GlassBox` element rules. | Move the test or change the rules. |
| <a id="gb0203"></a>GB0203 | error | L | `@GlassBoxFor` pattern matches no member. | Fix the pattern; it must match the whole name. |
| <a id="gb0204"></a>GB0204 | error | J L | Type not openable with `@GlassBoxFor`: not on the test classpath, JDK class, class of the project or the test code, annotation type, local or anonymous class, `var`, primitive, array, a type visible only through a Java 25 `import module`. Also, in a test compilation, a declaration that would open something of a library class while nothing of that class is opened for its test class: the build's source scan resolved the name differently from javac. | Name a library class type; use `@GlassBox` for project classes. For a name the scan resolved differently, write it fully qualified or import it by name. |
| <a id="gb0205"></a>GB0205 | error | J | `@GlassBoxFor` attribute value is not a literal. | Write the value inline; declarations are parsed before compilation. |
| <a id="gb0206"></a>GB0206 | error | J | Access kind (`read`, `write`, `call`, `reference`, `new`, `extend`) excluded by `allow`/`deny`. | Change the access or the declaration. |
| <a id="gb0207"></a>GB0207 | error | L | `@GlassBoxFor` pattern matches only members of a superclass. | `inherited = true`. |
| <a id="gb0208"></a>GB0208 | error | - | Reserved: ambiguous type name. javac reports it today. | Single-type import. |
| <a id="gb0212"></a>GB0212 | error | J V | Main code uses `glassbox-api`; or `glassbox-api`, `glassbox-core`, `glassbox-javac` or `glassbox-rules` is on the main runtime classpath or in a produced archive (also nested in a Spring Boot jar or war, and found by its content inside any nested jar, for example an EAR's or a distribution's `lib/`, up to three archives deep; a nested archive that cannot be read counts as not found). Only `glassbox-annotation` belongs in main code. | `testImplementation` / `<scope>test</scope>` for `glassbox-api`; drop engine dependencies, the plugins bring them. Deliberate opt-out, findings become warnings: see `allowGlassBoxInMain` in [configuration](configuration.md). |
| <a id="gb0213"></a>GB0213 | error | J | A class annotated with `io.quarkus.test.junit.QuarkusTest`, `QuarkusIntegrationTest`, `io.quarkus.test.junit.main.QuarkusMainTest` or `io.quarkus.test.component.QuarkusComponentTest`, a subclass of it, a class annotated with a custom annotation that is meta-annotated with one of them (any depth), a class nested in it, or a lambda or anonymous class in it, accesses an opened member (`@GlassBox` or `@GlassBoxFor`). Quarkus loads the application classes itself from the compiler output, not the opened copies, so the access would fail at runtime with `IllegalAccessError`. Reported at the access instead of the access rules; plain JUnit tests are unaffected. Not detected: an access in a plain base class that a Quarkus test extends, or in a plain helper class a Quarkus test calls; it still fails at runtime with `IllegalAccessError`; also not detected: a component test registered only through a `@RegisterExtension QuarkusComponentTestExtension` field, without the annotation. Example: `@QuarkusTest class PriceTest { void t(Price p) { p.discount(); } }` with a private `discount()` opened for tests. | Move the access into a plain JUnit test (no Quarkus annotation) and test the member there; keep opened-member access out of base classes and helpers used by Quarkus tests. Not supported in 2.0.0. |

## Transformation

| Id | Default | By | Trigger | Fix |
|---|---|---|---|---|
| <a id="gb0301"></a>GB0301 | error | T L J | Opening changes virtual dispatch: a subclass would override the method and existing calls would dispatch to it, it would win over an inherited default method, or a test class declares a method with its signature ([dispatch](semantics.md#dispatch)). | Narrow the selection, rename, or `accept = OVERRIDE` with a reason. |
| <a id="gb0302"></a>GB0302 | error | T L | Opened element or its class carries an annotation under `frameworkPackages` ([frameworks](semantics.md#frameworks)). | `accept = FRAMEWORK` with a reason, or adjust `frameworkPackages`. |
| <a id="gb0303"></a>GB0303 | error | T L | A class file of a library, or of the project, that GlassBox cannot process: newer than major 72 (Java 28), or a class file of the project that is truncated or damaged (the finding names the file). No output is written. A library class file that is newer or malformed (no class file, truncated, damaged), such as a `META-INF/versions/<N>/` class of a multi-release jar, is skipped with a warning instead, unless a `@GlassBoxFor` opens that class (also its versioned copy): the finding names `jar!/entry`, the class stays unchanged in the test copy, and a policy that switches `GB0303` off silences it. A `@GlassBoxFor` whose class was skipped opens nothing; with `GB0303` switched off that is still reported as a warning. | Upgrade GlassBox; rebuild or re-download a damaged library. |
| <a id="gb0304"></a>GB0304 | warn | L | Jar signature removed from the test copy; code that verifies its signature at runtime fails in tests. | None needed; raise to `error` to forbid it. |
| <a id="gb0305"></a>GB0305 | error | T L | A subclass declares a method that would override an opened `final` method; the JVM refuses to load the subclass in tests, with or without calls ([dispatch](semantics.md#dispatch)). No `accept`: accepting it cannot stop the JVM from refusing to load the class. | Narrow the selection, or rename or make the subclass method private or static. |
| <a id="gb0306"></a>GB0306 | warn | T L | A class outside the output (a JDK or classpath class, read to resolve supertypes) could not be read, for example because the JDK that runs the build is newer than the bundled ASM supports. It is treated as not found, so the dispatch and framework checks may miss what it declares. The same applies to a classpath file named `.jar` or `.zip` that cannot be opened as an archive; its classes are treated as not found. One warning names the first class or archive. | Upgrade GlassBox, or build with a JDK it supports; rebuild or re-download a corrupt archive. |

## Runtime and governance

| Id | Default | By | Trigger |
|---|---|---|---|
| <a id="gb0501"></a>GB0501 | none | - | Reserved: opened element not used by any test. |
| <a id="gb0502"></a>GB0502 | error | J T | Project version reached `until` (`2.0.0-SNAPSHOT < 2.0.0`; a project version is read leniently: `6.4.0.CR1`, `.M1`, `.Alpha1`, `.RC2`, `.BUILD-SNAPSHOT` are below `6.4.0`, `6.4.0.Final`, `6.4.0-Final`, `.RELEASE`, `.GA` and any other qualifier equal `6.4.0`; when both pre-releases are release-stage markers (`alpha < beta < M < RC = CR`) the stage and then the number decide, so `6.4.0.RC2` does not reach `until` `6.4.0-RC3`; `SNAPSHOT`, a marker with more than one number (`rc.1.5`) and any other pre-release are compared by semantic versioning, case-insensitive, with numbers lowest, then `SNAPSHOT`, then other words (unlike Maven and Gradle, which put a snapshot above a release candidate), so `2.0.0-SNAPSHOT` does not reach `2.0.0-rc.1`, see [semantics](semantics.md)). If the project version does not start with a number (`unspecified`), the rule is a warning: `until` is not checked. With `closeExpired` the element is no longer opened. javac reports it only when `requiredAttributes` lists `until` ([the project version](configuration.md#the-project-version)); otherwise the transform step reports it. Fix: remove the declaration or raise `until`. |
| <a id="gb0503"></a>GB0503 | error | - | Reserved: budget exceeded. |
| <a id="gb0504"></a>GB0504 | error | - | Reserved: baseline exceeded. |

## Release safety

| Id | Default | By | Trigger | Fix |
|---|---|---|---|---|
| <a id="gb0601"></a>GB0601 | error | V | A produced archive contains an opened class (anywhere in it, also in archives nested in it up to 8 levels deep, a deeper one is [`GB0603`](#gb0603); recognised by the `GlassBoxOpened` marker the transformer writes into it, also after relocation or instrumentation), a class with the shape of an opened class and wider flags than the compiler output (even relocated to another package; for a class opened with `@GlassBoxFor` the shape rule does not apply, because another version of the library may legitimately have wider access: there only GlassBox's own copy is a leak, recognised by its marker, by its exact bytes, or by its structure: a copy that lost the marker and differs from the test classpath original in access flags only, ignoring debug information, is still reported; a class that differs in structure is [`GB0604`](#gb0604)), or a main-jar class (also relocated, as `maven-shade-plugin` and Gradle Shadow write it) that grants more access than the compiler output: wider visibility, a dropped `final` or dropped `PermittedSubclasses` (`module-info.class` excepted; a class that merely differs, for example because its references were relocated, is fine). Always `error`. | Find the task or plugin that packages the opened classes ([release safety](release-safety.md)). |
| <a id="gb0602"></a>GB0602 | warn | V | `failOnLeak = false`: logged on every build that builds an archive (Gradle, once per project) or runs GlassBox (Maven, once per project); the severity setting does not apply. | Remove `failOnLeak = false`. |
| <a id="gb0603"></a>GB0603 | warn | V | A checked artifact is an archive or compressed file GlassBox cannot read (gzip, bzip2, xz, zstd, 7z, tar, rpm, deb, or a file named jar, war, ear, rar or jmod that is no zip; only zip-based jar, war, ear, rar, jmod and zip are read), or a script that starts with `#!` and has no archive behind it; or a class file inside an archive that cannot be read, however its bytes are damaged; or an archive nested more than 8 levels deep inside a checked artifact (`app.jar!/l1.jar!/.../l9.jar`, *the archive is nested more than 8 levels deep*); it was not checked for leaks. Files that cannot hold classes (POMs, signatures, SBOMs) are skipped. On Gradle an archive task's own check drops it for an archive that packs nothing GlassBox wrote (such as `distTar`), and `verifyGlassBoxNoLeak` applies the same test to the inputs of every archive task of the build, also one that is `UP-TO-DATE` or `FROM-CACHE`; a tar of this build that packs opened classes, also by way of a staging directory, keeps it, while a left-over archive of an earlier build gets none until its task runs again. | Verify the file by other means, or remove it from the artifacts to check. |
| <a id="gb0604"></a>GB0604 | warn | V | An archive packs a class of a library opened with `@GlassBoxFor` that is not the version the tests use: another class file at the same name, with wider access than the test classpath original, and neither its marker, nor its exact bytes, nor the original's structure (members, signatures, annotations, supertypes, instructions; opening changes only visibility, `final`, `PermittedSubclasses` and adds the marker). Usually the library at another version on the runtime classpath. It could also be a GlassBox opened copy that a post-processor (obfuscator, optimiser, shrinker, shading) rewrote beyond recognition, which is why it is reported at all ([release safety](release-safety.md#library-classes-in-an-archive)). Not raised when the archive's class grants no more access than the test version. Configurable like other rules; with `error` it fails the build while `failOnLeak` is set. | Check which version of the library the archive packs; run the leak check on the archive before any post-processing step. |
