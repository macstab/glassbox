# Contributing

1. Branch from `develop` (`feat/...`, `fix/...`) and open a pull request into `develop`.
2. Write [Conventional Commits](https://www.conventionalcommits.org): they decide the next version
   and become the changelog ([RELEASE.md](RELEASE.md#commit-message-format-conventional-commits)).
3. `./gradlew spotlessApply checkAll` must pass: `check`, the coverage gate, the IntelliJ plugin's tests and
   the VS Code extension's tests ([docs/development.md](docs/development.md)). `-Pglassbox.npm=` and
   `-Pglassbox.node=` name npm and node if the Gradle daemon does not find them.
4. Every fix comes with a test that fails without it. `./gradlew coverageReport` writes the coverage
   of all modules together to `build/reports/coverage/html`. `./gradlew coverageCheck` (CI runs it on
   Ubuntu) additionally fails if a package's line or branch coverage regresses below the floor in
   `packageCoverageFloors` (root `build.gradle.kts`): each floor is the coverage measured when it was
   set, rounded down to the next 5%. Raise a floor only after `coverageReport` shows the package
   really covers more, by the same rounding.

`develop` is merged into `main` for a release; every push to `main` that builds green is released.
