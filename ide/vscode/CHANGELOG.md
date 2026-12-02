# Changelog

Maintained by hand, per release of this extension (it ships on its own marketplace timeline, separate
from the root [CHANGELOG.md](../../CHANGELOG.md)).

## 1.0.0

- Tests use members opened with `@GlassBox` and `@GlassBoxFor` without access errors.
- Completion of opened members in tests, and of members not opened yet, which are opened when chosen.
- Quick fixes that open a member with `@GlassBox` (for all tests or only the current test class) or, for a library
  class, `@GlassBoxFor`, with a suggested reason and, for what looks like a secret, the risk `HIGH`.
- Reflection in tests rewritten into plain Java.
- CodeLens with the uses of an opened member in tests.
- Declaration checks with the rule ids of the build.
- Setup of the GlassBox agent with your consent, for all projects or one workspace.
