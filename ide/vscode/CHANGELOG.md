# Changelog

The extension carries the GlassBox version; the full history is in the root
[CHANGELOG.md](https://github.com/macstab/glassbox/blob/main/CHANGELOG.md).

## 2.0.0

- A reason is mandatory: a blank or missing one is an error (GB0112), and *Add missing GlassBox attributes* adds it
  with the caret in the quotes, as well as `until` where the project requires it (GB0113). With a GlassBox 1.x
  build these errors appear although the old build does not produce them; update the build to match.
- GB0108 (missing `@GlassBoxAudit` where the policy requires it) shows as a diagnostic with the fix.
- Optional *Add @GlassBoxAudit* on an opened element.
- Completion of `accept` (`GlassBox.FRAMEWORK`, `GlassBox.OVERRIDE`), of `risk` and of `until` in GlassBox annotations.
- *GlassBox: Find reflection usages* rewritten: lists the reflection in test code that GlassBox replaces, each with
  the rewrite as quick fix.
- Test runs of the Test Runner for Java get the opened classes of the last build and the `@GlassBoxFor` library
  copies; a missing or stale copy (checked by a fingerprint of the sources) warns and starts on the IDE's own
  classpath.
- Adding the agent keeps the other JVM arguments of the Java language server, those of the Java extension's
  default too.
- The agent goes into the user settings only, never the workspace's (its path is that of one machine); an agent that
  older versions put into the workspace settings is offered a *Move* to the user settings.
- A workspace value of `java.jdt.ls.vmargs` (for example a committed `.vscode/settings.json`) replaces the user value
  completely, so the Java language server started without the agent and nothing said so. The extension now notices
  it and offers to *Move* the workspace arguments into the user settings (appended in their order, so the workspace
  values still win; a workspace collector replaces the user one; with the agent); declining warns
  that GlassBox is not active in the workspace, and *Don't Ask Again* is remembered per workspace.
  The *Move* of an agent from older versions also ends with the agent in the effective value. A workspace value
  that holds an older agent counts as replacing the user value too: adding or updating the agent offers the *Move*
  instead of a reload that would start the old agent.
- The fixes no longer suggest `Risk.HIGH`: `@GlassBoxFor` has no risk attribute any more; the risk belongs to the
  optional `@GlassBoxAudit`.
- Removing the agent clears a user value that only repeats the default arguments of the Java extension.

## 1.0.0

First release.

- No access errors in tests for members opened with `@GlassBox` and `@GlassBoxFor`.
- Quick fixes that open a member with `@GlassBox` (all tests or one test class) or `@GlassBoxFor`.
- Completion of members not opened yet, opened when chosen.
- Reflection in tests rewritten into plain Java.
- CodeLens with the uses of an opened member in tests.
- Declaration diagnostics with the build's rule ids.
- Agent setup in `java.jdt.ls.vmargs` on consent, for all projects or one workspace.
