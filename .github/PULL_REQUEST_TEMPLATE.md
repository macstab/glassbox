## What and why

<!-- What changed, and why. Link an issue if there is one. -->

## Checklist

- [ ] Branched from `develop`, targeting `develop`.
- [ ] `./gradlew spotlessApply checkAll` passes locally.
- [ ] Every fix or feature has a test that fails without the change.
- [ ] Coverage did not drop below a package's floor (`./gradlew coverageCheck`), or the floor was
  raised with evidence.
- [ ] Commit messages are [Conventional Commits](https://www.conventionalcommits.org); each carries
  `Signed-off-by:` (`git commit -s`).
- [ ] Documentation that describes the changed behavior is updated in the same pull request
  (`docs/rules.md`, `docs/ide.md`, `docs/configuration.md`, `docs/semantics.md`, as relevant).
- [ ] One logical change per pull request.

See [CONTRIBUTING.md](../CONTRIBUTING.md) for details.
