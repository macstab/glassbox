# Contributing

1. Branch from `develop` (`feat/...`, `fix/...`) and open a pull request into `develop`.
2. Write [Conventional Commits](https://www.conventionalcommits.org): they decide the next version
   and become the changelog ([RELEASE.md](RELEASE.md#commit-message-format-conventional-commits)).
3. `./gradlew spotlessApply check` must pass; for IDE changes also
   `./gradlew -p ide/intellij test` and `npm test` in `ide/vscode` ([docs/development.md](docs/development.md)).
4. Every fix comes with a test that fails without it. `./gradlew coverageReport` writes the coverage
   of all modules together to `build/reports/coverage/html`.

`develop` is merged into `main` for a release; every push to `main` that builds green is released.
