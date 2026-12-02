# Rules

Every diagnostic has a stable id. Ids are never reused. Severities can be changed per rule with
`severity("GB0301", "warn")` (Gradle) or `<severities><GB0301>warn</GB0301></severities>` (Maven).

Severities: `none` disables a rule, `info`, `warn`, `error` fails the build.

## Declarations (`GB01xx`)

Reported by the javac plugin at the annotation, and again by the transformation.

| Id | Default | Meaning | Fix |
|---|---|---|---|
| <a id="gb0101"></a>GB0101 | error | The element cannot be opened: enum constructor, local or anonymous class, synthetic element. | Annotate a supported element; see [semantics](semantics.md#not-supported). |
| <a id="gb0102"></a>GB0102 | warn | The element is already at least as visible as requested. | Remove `@GlassBox` or request a wider `visibility`. |
| <a id="gb0103"></a>GB0103 | error | An attribute has an invalid value (`visibility`, access kind, `accept`, `until`), or a top-level type is opened as `protected`. | Use the constants on `GlassBox`. |
| <a id="gb0104"></a>GB0104 | error | Attributes are combined invalidly: `all`/`fields`/… on a member, `unseal` on a member or on a type that is not sealed, or `accept` while the policy forbids it. | Move the selection to the type, or remove `accept`. |
| <a id="gb0105"></a>GB0105 | error | A regular expression does not compile. | Fix the pattern; the message names the position. |
| <a id="gb0106"></a>GB0106 | error | The type is denied by `targets.deny`. | Do not open it, or change the policy. |
| <a id="gb0107"></a>GB0107 | error | The member is denied by `members.deny` (name) or `members.denyTypes` (field type). | Do not open it, or change the policy. |
| <a id="gb0108"></a>GB0108 | error | Reserved: audit data required by the policy is missing. Not reported yet. | – |
| <a id="gb0109"></a>GB0109 | error | Reserved: the risk level exceeds the allowed maximum. Not reported yet. | – |
| <a id="gb0110"></a>GB0110 | error | `accept` is used without a reason. | `@GlassBox(value = "why", accept = …)`. |
| <a id="gb0111"></a>GB0111 | info | A type is opened, but its implicit constructor keeps the original visibility. | Add `constructors = true`. |

## Test access (`GB02xx`)

Reported by the javac plugin while the tests compile, at the access or the declaration; `GB0203` and `GB0207`
by `glassboxLibraries<Suite>` (Gradle) or the `transform` goal (Maven), naming the declaration's file and line.

| Id | Default | Meaning | Fix |
|---|---|---|---|
| <a id="gb0201"></a>GB0201 | error | A member opened by `@GlassBoxFor` is used by a test class that has no matching declaration; the message names the classes that declared it. | Declare `@GlassBoxFor` in the test class or a superclass. |
| <a id="gb0202"></a>GB0202 | error | The top-level test class is not allowed by the project's `access` rules or by the rules of the `@GlassBox`. | Move the test, or change the rules. |
| <a id="gb0203"></a>GB0203 | error | A pattern of `@GlassBoxFor` matches no member. | Fix the pattern; patterns match the whole name. |
| <a id="gb0204"></a>GB0204 | error | The type cannot be opened with `@GlassBoxFor`: not on the test classpath, a JDK class, a class of this project or of the test code, `var`, a primitive or an array. | Name the class type; use `@GlassBox` for classes of the project. |
| <a id="gb0205"></a>GB0205 | error | An attribute value of `@GlassBoxFor` is not a literal. | Write the value directly; declarations are read before compilation. |
| <a id="gb0206"></a>GB0206 | error | The access kind (read, write, call, reference, new, extend) is not allowed by `allow`/`deny`. | Change the access or the declaration. |
| <a id="gb0207"></a>GB0207 | error | A pattern only matches members of a superclass. | Add `inherited = true`. |
| <a id="gb0208"></a>GB0208 | error | Reserved: ambiguous type names. javac reports them itself today. | Use a single-type import. |
| <a id="gb0209"></a>GB0209 | error | Reserved for `mutable`, which is not supported yet. | – |
| <a id="gb0212"></a>GB0212 | error | The test API (`glassbox-api`, `@GlassBoxFor`) is used by main code, or the test API or GlassBox's engine (`glassbox-core`, `glassbox-javac`, `glassbox-rules`) is on the runtime classpath of the main code or in a produced archive, also nested in a Spring Boot jar or a war. Only `glassbox-annotation` belongs to the main code, and it has no runtime effect. | Declare `glassbox-api` with `testImplementation` / `<scope>test</scope>`; remove dependencies on the engine, the Gradle and Maven plugins bring it themselves. To allow it on purpose: `glassbox { allowGlassBoxInMain = true }`, `-Pglassbox.allowGlassBoxInMain=true`, `-Dglassbox.allowGlassBoxInMain=true` (Maven) or `GLASSBOX_ALLOW_GLASSBOX_IN_MAIN=true`; the findings become warnings and every build warns that the check is off. |

## Transformation (`GB03xx`)

| Id | Default | Meaning | Fix |
|---|---|---|---|
| <a id="gb0301"></a>GB0301 | error | Opening a method changes virtual dispatch: a subclass would override it, or it would win over an inherited default method. Also reported for test classes that declare a method with the signature of an opened private method. | Narrow the selection, rename, or `accept = GlassBox.OVERRIDE` with a reason. See [dispatch](semantics.md#dispatch). |
| <a id="gb0302"></a>GB0302 | error | The opened element or its class carries a framework annotation. | `accept = GlassBox.FRAMEWORK` with a reason, or adjust `frameworkPackages`. |
| <a id="gb0303"></a>GB0303 | error | A class file is newer than the supported maximum (72, Java 28). | Upgrade GlassBox. |
| <a id="gb0304"></a>GB0304 | warn | A jar signature was removed from the test copy of a jar opened with `@GlassBoxFor`. Code that verifies the signature at runtime fails in tests. | none, or open the class another way |

## Runtime (`GB04xx`)

| Id | Default | Meaning |
|---|---|---|
| <a id="gb0401"></a>GB0401 | warn | Reserved: a dependency-injection proxy was unwrapped; the listed advisors are bypassed for calls through that field. Not reported yet. |

## Governance (`GB05xx`)

| Id | Default | Meaning |
|---|---|---|
| <a id="gb0501"></a>GB0501 | none | Reserved: an opened element is not used by any test. Not reported yet. |
| <a id="gb0502"></a>GB0502 | error | The element expired: the project version reached `until`. `2.0.0-SNAPSHOT` is lower than `2.0.0`. |
| <a id="gb0503"></a>GB0503 | error | Reserved: a budget is exceeded. Not reported yet. |
| <a id="gb0504"></a>GB0504 | error | Reserved: the baseline is exceeded. Not reported yet. |

## Release safety (`GB06xx`)

| Id | Default | Meaning | Fix |
|---|---|---|---|
| <a id="gb0601"></a>GB0601 | error | An opened class, or a copy with widened access flags, is in a produced archive, or the main jar differs from the compiler output. | Find the task or plugin that packages the opened classes. |
| <a id="gb0602"></a>GB0602 | warn | Leak verification is disabled. | Remove `failOnLeak = false`. |
