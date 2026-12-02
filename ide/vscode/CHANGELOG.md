# Changelog

The extension carries the GlassBox version; the full history is in the root
[CHANGELOG.md](https://github.com/macstab/glassbox/blob/main/CHANGELOG.md).

## 1.0.0

First release.

- No access errors in tests for members opened with `@GlassBox` and `@GlassBoxFor`.
- Quick fixes that open a member with `@GlassBox` (all tests or one test class) or `@GlassBoxFor`.
- Completion of members not opened yet, opened when chosen.
- Reflection in tests rewritten into plain Java.
- CodeLens with the uses of an opened member in tests.
- Declaration diagnostics with the build's rule ids.
- Agent setup in `java.jdt.ls.vmargs` on consent, for all projects or one workspace.
