# Release Process

GlassBox is released from `main` only, automatically, on every push that builds green. `develop` and
feature branches are built and tested; nothing is published from them.

## Branching model

- `develop` - ongoing work. Every push runs *Build & Test*; nothing is published.
- `main` - release branch. After a successful *Build & Test* of a push, *Semantic Release* reads
  the conventional commits since the last tag, picks the next version, sets it in
  `gradle.properties`, writes `CHANGELOG.md`, commits `chore(release): X.Y.Z`, tags `X.Y.Z` (bare,
  no `v`) and creates the GitHub release. The release is then merged back into `develop`, which
  takes the released version; any other conflict fails the job for a manual merge.
- The tag push starts the publishing of the artifacts (see *Publishing*).

The tag `0.0.0` on the first commit is the baseline: the first `feat:` commit on `main` releases
`0.1.0`.

## One version

`gradle.properties` holds the version of every artifact. semantic-release sets it; nobody edits it
by hand. The Maven plugin takes it as `${revision}` (`-Drevision=...`, set by the Gradle build;
`flatten-maven-plugin` writes the resolved version into the installed and deployed POM), the
IntelliJ plugin and the VS Code extension read it from `gradle.properties`.

## Commit message format (Conventional Commits)

| Type | Version bump | Example |
|---|---|---|
| `feat:` | minor | `feat(gradle): open classes of test fixtures` |
| `fix:`, `perf:`, `refactor:`, `chore:`, `revert:` | patch | `fix(javac): report GB0201 for method references` |
| `feat!:` or a `BREAKING CHANGE:` footer | major | `feat!: rename the access rules` |
| `docs:`, `test:`, `build:`, `ci:`, `style:` | none | `docs: explain @GlassBoxFor scopes` |

`CHANGELOG.md` is written by semantic-release from these messages. Describe a change in its commit
message, not by editing the changelog.

## Signing

Every release artifact is signed with the Macstab release key: the jars, their `-sources` and
`-javadoc` jars, the POMs and the Gradle module metadata (all modules but the Gradle plugin, which
publishes none) each get a `.asc` signature, published next to them; the IDE artifacts are signed the same way. A release without a key is refused before
anything is uploaded (`publish*` fails with *Release X.Y.Z must be signed*); the internal
`build/local-repo` of the integration tests is exempt.

- Locally: the key ring in `~/.gradle/gradle.properties`:
  ```properties
  signing.keyId=<last 8 characters of the key id>
  signing.password=<passphrase>
  signing.secretKeyRingFile=/path/to/secring.gpg
  ```
- CI: the ASCII-armoured key and its passphrase as `ORG_GRADLE_PROJECT_signingKey` /
  `ORG_GRADLE_PROJECT_signingPassword` (Gradle) and `MAVEN_GPG_KEY` / `MAVEN_GPG_PASSPHRASE` (Maven
  plugin, Bouncy Castle signer: `./mvnw -f glassbox-maven-plugin/pom.xml -Prelease ...`).

Verify a download with the public key: `gpg --verify glassbox-rules-X.Y.Z.jar.asc glassbox-rules-X.Y.Z.jar`.

## Publishing

| Artifact | Target |
|---|---|
| `glassbox-annotation`, `-api`, `-rules`, `-core`, `-javac`, `glassbox-gradle-plugin` (+ plugin marker) | GitHub Packages (`./gradlew publish`); every publish also lands in `build/staging-deploy` |
| `glassbox-maven-plugin` | GitHub Packages (`./mvnw -f glassbox-maven-plugin/pom.xml -Prelease deploy -Drevision=X.Y.Z`) |
| IntelliJ plugin, VS Code extension, Eclipse plugin and update site, NetBeans plugin, JDT agent, javac agent | GitHub release assets with `.asc` signatures and `SHA256SUMS` |
| Maven Central | `publish-release.yml` when the `CENTRAL_USERNAME` / `CENTRAL_PASSWORD` secrets (a Central Portal user token) exist; otherwise manual, from the tag (below) |

`publish-release.yml` runs on the tag push, in the `release` environment, built like the release
workflow of the Macstab chaos libraries: it checks the tagged commit with `--no-build-cache`, tests the
IntelliJ plugin, publishes the libraries and the Gradle plugin (`./gradlew publish`) and the Maven
plugin to GitHub Packages, signs the IDE artifacts (IntelliJ plugin, VS Code extension, Eclipse plugin,
NetBeans plugin, both compiler agents) with the release key, verifies every signature, attaches them
with `SHA256SUMS` to the GitHub release and attests the build provenance of everything it published.
A re-run of a failed release does not upload a version that is already in GitHub Packages again; it
rebuilds those artifacts (the build is reproducible) and continues with the remaining steps.

### Maven Central (manual, without the Central secrets)

With a Central Portal user token as `ossrhUsername` / `ossrhPassword` in `~/.gradle/gradle.properties`
and as server `ossrh` in `~/.m2/settings.xml`:

```bash
git fetch --tags && git checkout X.Y.Z
./gradlew clean check
./gradlew publishAllPublicationsToOSSRHRepository        # libraries and Gradle plugin, signed
./gradlew :glassbox-maven-plugin:publishLibraries
./mvnw -f glassbox-maven-plugin/pom.xml -Prelease deploy -Drevision=X.Y.Z -DskipTests -Dinvoker.skip=true \
  -DaltDeploymentRepository=ossrh::https://ossrh-staging-api.central.sonatype.com/service/local/staging/deploy/maven2/
# hand the staged uploads over to the Central Portal
curl -X POST -H "Authorization: Bearer $(printf '%s:%s' "$OSSRH_USERNAME" "$OSSRH_PASSWORD" | base64)" \
  https://ossrh-staging-api.central.sonatype.com/manual/upload/defaultRepository/com.macstab.glassbox
```

(`./gradlew publish` would also upload to GitHub Packages when `gpr.user` / `gpr.token` are set, which
refuses an existing version.) Then publish the deployment at https://central.sonatype.com/ ->
Deployments.

## Required GitHub setup

| Secret | Used by | Purpose |
|---|---|---|
| `BOT_GITHUB_TOKEN` | semantic-release | push the release commit and tag, create the release, merge into develop; tags pushed with it start workflows |
| `BOT_USER_NAME`, `BOT_USER_EMAIL` | semantic-release | git identity of the merge into develop |
| `SIGNING_KEY`, `SIGNING_PASSWORD` | publishing, secrets of the `release` environment | the ASCII-armoured release key and its passphrase |
| `CENTRAL_USERNAME`, `CENTRAL_PASSWORD` | publishing, secrets of the `release` environment (optional) | a Central Portal user token for the namespace `com.macstab.glassbox`; without it Maven Central is skipped |

Create the `release` environment (`Settings -> Environments`) with required reviewers: a release
publish then waits for an approval, and the signing secrets are readable only there.

## Workflows

- `build.yml` (*Build & Test*) - pushes to `main`, `develop`, `feat/**`, `fix/**` and pull requests,
  in two stages on Ubuntu and Windows. Stage 1: formatting, compilation, every module's unit tests on the
  default JDK and the static checks. Stage 2 starts only when stage 1 passed, one job per part, all in
  parallel: the other JDKs (17, 21, 27, early access), the Maven 3 and Maven 4 integration tests, the
  Gradle TestKit matrix, the Eclipse integration test, the performance benchmark, the coverage
  thresholds, the IntelliJ plugin against IntelliJ IDEA 2026.2 and the VS Code extension. Nightly, to
  catch new early-access JDKs.
- `publish-release.yml` - on a release tag; see *Publishing*. A wrong `SIGNING_KEY` or
  `SIGNING_PASSWORD` fails the run before anything is uploaded.
- `semantic-release.yml` - after a successful *Build & Test* of a push to `main`; the release image
  is pinned by digest, and the bot token reaches git as a request header, never in a remote URL
  (`.github/scripts/back-merge.sh`).

Every workflow validates the Gradle wrapper and checks out with `persist-credentials: false`.
