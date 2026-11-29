# Rules

Every diagnostic has a stable id. Ids are never reused. Severities can be changed per rule with
`severity("GB0301", "warn")` (Gradle) or `<severities><GB0301>warn</GB0301></severities>` (Maven).

Severities: `none` disables a rule, `info`, `warn`, `error` fails the build.

## Declarations (`GB01xx`)

Reported by the javac plugin at the annotation, and again by the transformation.

| Id | Default | Meaning | Fix |
|---|---|---|---|
| <a id="gb0101"></a>GB0101 | error | The element cannot be opened: interface, annotation type, their members, enum constructor, local or anonymous class. | Annotate a supported element; see [semantics](semantics.md#not-supported). |
| <a id="gb0102"></a>GB0102 | warn | The element is already at least as visible as requested. | Remove `@GlassBox` or request a wider `visibility`. |
| <a id="gb0103"></a>GB0103 | error | An attribute has an invalid value (`visibility`, access kind, `accept`, `until`), or a top-level type is opened as `protected`. | Use the constants on `GlassBox`. |
| <a id="gb0104"></a>GB0104 | error | Attributes are combined invalidly: `all`/`fields`/… on a member, or `accept` while the policy forbids it. | Move the selection to the type, or remove `accept`. |
| <a id="gb0105"></a>GB0105 | error | A regular expression does not compile. | Fix the pattern; the message names the position. |
| <a id="gb0106"></a>GB0106 | error | The type is denied by `targets.deny`. | Do not open it, or change the policy. |
| <a id="gb0107"></a>GB0107 | error | The member is denied by `members.deny` (name) or `members.denyTypes` (field type). | Do not open it, or change the policy. |
| <a id="gb0108"></a>GB0108 | error | Audit data required by the policy is missing. | Add `@GlassBoxAudit`. |
| <a id="gb0109"></a>GB0109 | error | The risk level exceeds the allowed maximum. | Lower the risk or do not open the element. |
| <a id="gb0110"></a>GB0110 | error | `accept` is used without a reason. | `@GlassBox(value = "why", accept = …)`. |
| <a id="gb0111"></a>GB0111 | info | A type is opened, but its implicit constructor keeps the original visibility. | Add `constructors = true`. |

## Test access (`GB02xx`)

| Id | Default | Meaning |
|---|---|---|
| <a id="gb0201"></a>GB0201 | error | An opened member is used from a test class without a matching declaration. |
| <a id="gb0202"></a>GB0202 | error | The test class or package is not allowed by the access rules. |
| <a id="gb0203"></a>GB0203 | error | A pattern matches no member. |
| <a id="gb0204"></a>GB0204 | error | The type cannot be opened (JDK class, interface-typed field, denied). |
| <a id="gb0205"></a>GB0205 | error | An attribute value is not a literal. |
| <a id="gb0206"></a>GB0206 | error | The access kind (read, write, call, …) is denied. |
| <a id="gb0207"></a>GB0207 | error | The member is declared in a superclass; `inherited = true` is needed. |
| <a id="gb0208"></a>GB0208 | error | A type name is ambiguous. |
| <a id="gb0209"></a>GB0209 | error | `mutable` is used on a static or constant field. |

## Transformation (`GB03xx`)

| Id | Default | Meaning | Fix |
|---|---|---|---|
| <a id="gb0301"></a>GB0301 | error | Opening a method changes virtual dispatch: a subclass would override it, or it would win over an inherited default method. | Narrow the selection, rename, or `accept = GlassBox.OVERRIDE` with a reason. See [dispatch](semantics.md#dispatch). |
| <a id="gb0302"></a>GB0302 | error | The opened element or its class carries a framework annotation. | `accept = GlassBox.FRAMEWORK` with a reason, or adjust `frameworkPackages`. |
| <a id="gb0303"></a>GB0303 | error | A class file is newer than the supported maximum (72, Java 28). | Upgrade GlassBox. |
| <a id="gb0304"></a>GB0304 | info | A jar signature was removed from a test copy. | none |

## Runtime (`GB04xx`)

| Id | Default | Meaning |
|---|---|---|
| <a id="gb0401"></a>GB0401 | warn | A dependency-injection proxy was unwrapped; the listed advisors are bypassed for calls through that field. |

## Governance (`GB05xx`)

| Id | Default | Meaning |
|---|---|---|
| <a id="gb0501"></a>GB0501 | none | An opened element is not used by any test. |
| <a id="gb0502"></a>GB0502 | error | The element expired: the project version reached `until`. `2.0.0-SNAPSHOT` is lower than `2.0.0`. |
| <a id="gb0503"></a>GB0503 | error | A budget is exceeded. |
| <a id="gb0504"></a>GB0504 | error | The baseline is exceeded. |

## Release safety (`GB06xx`)

| Id | Default | Meaning | Fix |
|---|---|---|---|
| <a id="gb0601"></a>GB0601 | error | An opened class, or a copy with widened access flags, is in a produced archive, or the main jar differs from the compiler output. | Find the task or plugin that packages the opened classes. |
| <a id="gb0602"></a>GB0602 | warn | Leak verification is disabled. | Remove `failOnLeak = false`. |
