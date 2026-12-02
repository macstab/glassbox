# Security Policy

Report vulnerabilities privately; every report is read and answered.

## Reporting a vulnerability

**Do not open a public GitHub issue for a security vulnerability.**

Email **info@macstab.com** with the subject prefix `[SECURITY]`. Include what you have:

- affected version(s) and module (`glassbox-core`, `glassbox-javac`, `glassbox-gradle-plugin`,
  `glassbox-maven-plugin`, an IDE integration, …)
- build tool and version, JDK, IDE and its version if the report involves an IDE agent
- reproduction steps, a minimal project, or a failing test case
- impact: what an attacker gains, and what access or trust they need first
- the name or alias to credit, if you want credit

A short report now is more useful than a polished one later; follow-up questions come by email.

## What you can expect

| When | What happens |
|---|---|
| Within **72 hours** | Acknowledgement that the report was received |
| Within **7 days** | Initial triage: confirmed, needs more information, or out of scope |
| During investigation | Updates as the picture clarifies, usually weekly |
| At fix-ready | Coordinated release date agreed with you; CVE / GHSA requested where applicable |
| **30 days** after the fix release | Public security advisory; reporter credited unless they asked otherwise |

## Supported versions

Security fixes are backported to:

- the current major version: latest minor, latest patch
- the previous major version, for **6 months** after a new major version is released

Older versions receive no security backports. Releases are listed on the
[releases page](https://github.com/macstab/glassbox/releases).

## Threat model

GlassBox opens private members for test code without reflection. It does that in two places, and each
has its own trust boundary.

**The build plugins** (Gradle, Maven) write an opened copy of the affected classes into a directory
that is never an output of the main source set — `build/glassbox/classes` / `target/glassbox-classes`,
never `build/classes`, `target/classes`, `target/test-classes` or a dependency jar — and only the
configured test tasks or goals see it. Every build then re-reads every produced archive
(`verifyGlassBoxNoLeak`, `glassbox:verify`) and fails it if an opened class, or a copy with wider
access flags, made it into what gets published. See [`docs/release-safety.md`](docs/release-safety.md)
for the full mechanism. The policy the plugins write, `build/glassbox/policy.json` /
`target/glassbox/policy.json`, is trusted: it is build output, produced from the same `@GlassBox`
annotations and build configuration that already control what is opened, and read back by the
javac plugin, the IDE agents and the IDE plugins.

**The IDE integrations** go further, because the compiler an IDE runs in the editor has no extension
point for access decisions. Eclipse and VS Code compile with the Eclipse compiler (ECJ); a Java agent
weaves `canBeSeenBy` and the related visibility checks of ECJ as it loads (`ide/jdt`), so that a
rejected access the build rules allow is turned into an allowed one. NetBeans compiles with its own
javac (nb-javac); a second agent weaves javac's `Resolve` and `Log` classes the same way (`ide/javac-agent`).
Both run inside the IDE's own JVM, with the IDE's own permissions, not a sandbox, and both fall back to
the compiler's unmodified result on any failure to decide. They change nothing in the main-code path:
only accesses from recognized test sources are ever affected.

Because these agents are not an official compiler API, the Eclipse, VS Code and NetBeans plugins copy
the agent jar bundled with them to a stable, per-user location (`~/.glassbox/agents/`) and add
`-javaagent:<path>` to the IDE's own startup configuration — `eclipse.ini`, the
`java.jdt.ls.vmargs` setting of the Red Hat Java extension, or `netbeans.conf`'s
`netbeans_default_options` — so the agent starts with the IDE every time. Each plugin asks before doing
this and only acts with the user's consent (a dialog in Eclipse, a notification in NetBeans, a prompt
with a per-scope choice and a persisted "Never" in VS Code); none of them silently reconfigure the IDE.
IntelliJ IDEA needs none of this: it has an extension point for exactly this decision
(`JavaErrorFilter`), so the IntelliJ plugin is a plain plugin with no agent and no startup file edits.

## In scope

- An opened class, or a copy of it with widened access flags, that reaches a published artifact
  (a jar, `test-jar`, a Spring Boot or shaded jar, a WAR, a Maven install/deploy) in spite of
  `verifyGlassBoxNoLeak` / `glassbox:verify`.
- A way to make the release-safety check pass, or not run, on a build that actually leaks opened
  classes — including `failOnLeak = false` taking effect without logging `GB0602`.
- Agent weaving (`ide/jdt`, `ide/javac-agent`) that changes an access decision for **main** code, or
  for test code the project's rules do not allow, rather than only for an access the build itself would
  accept.
- Code execution, path traversal, or any effect beyond the documented GlassBox configuration triggered
  by a crafted `policy.json`, `@GlassBox`/`@GlassBoxFor` value, or other project input, beyond what the
  project's own build already controls.
- Tampered release assets: a mismatch between a published artifact and its signature or `SHA256SUMS`
  (see [RELEASE.md](RELEASE.md)), or compromise of the build or publishing pipeline.
- The `eclipse.ini` / `netbeans.conf` / `java.jdt.ls.vmargs` edit itself: a planted symlink followed
  while writing, a non-atomic write that can leave the file half-written, or the agent being added
  without the consent step described above.

## Not in scope

- **Behaviour the project configured.** `@GlassBox`, `@GlassBoxFor` and the policy only ever widen
  access the way the annotations and the policy say; a test accessing exactly what the project opened
  for it is GlassBox doing its job, not a vulnerability.
- **Test code using what it opened by design.** `@GlassBoxFor` restricts access to the declaring test
  class, its nested classes, lambdas and subclasses (`GB0201`); a test outside that set failing to
  compile is the control working, not a bypass.
- **An IDE or build tool already compromised**, or a developer machine an attacker already controls.
  Adding `-javaagent` to a startup file an attacker can already write is not a new trust boundary.
  The agent setup only ever happens with the consent step above, on a machine already trusted to run
  the IDE and the build.
- **Third-party code** this project does not vendor (the JDK, ECJ, nb-javac, Gradle, Maven, the IDEs
  themselves, the Red Hat Java extension); report it upstream.

## Credit

Researchers are credited in the published advisory and in the release notes. To stay anonymous, say
so in the report.

## Thanks

Vulnerability research is unpaid and often thankless work that makes everyone safer. It is appreciated.
