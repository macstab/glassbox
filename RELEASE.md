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

The actual bump rules live in the release image's `/configs/.releaserc-gradle.json`, not in this
repository; `semantic-release.yml` only names the image (pinned by digest) and that config file
(`CONFIG_FILE`). The table above describes the Angular preset it configures; verify against that
file, not this table, if the two ever disagree.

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
- CI (GitHub Packages and the GitHub release only): the ASCII-armoured key and its passphrase as
  `ORG_GRADLE_PROJECT_signingKey` / `ORG_GRADLE_PROJECT_signingPassword` (Gradle) and `MAVEN_GPG_KEY` /
  `MAVEN_GPG_PASSPHRASE` (Maven plugin, Bouncy Castle signer: `./mvnw -f glassbox-maven-plugin/pom.xml
  -Prelease ...`).

Verify a download with the public key: `gpg --verify glassbox-rules-X.Y.Z.jar.asc glassbox-rules-X.Y.Z.jar`.

## Publishing

**Maven Central and the plugin marketplaces are published by hand, on the releasing machine, with keys
and tokens that exist only there.** No workflow can reach them. A wrong upload to Central cannot be
undone, so it is done deliberately, step by step, after the release was tested locally.

| Artifact | Target | How |
|---|---|---|
| `glassbox-annotation`, `-api`, `-rules`, `-core`, `-javac`, `glassbox-gradle-plugin` (+ plugin marker) | GitHub Packages | `publish-release.yml` on the tag |
| | Maven Central | by hand, [below](#maven-central) |
| `glassbox-maven-plugin` | GitHub Packages | `publish-release.yml` on the tag |
| | Maven Central | by hand, [below](#maven-central) |
| `glassbox-gradle-plugin` | Gradle Plugin Portal | not set up yet, [below](#gradle-plugin-portal) |
| IntelliJ plugin, VS Code extension, Eclipse plugin and update site, NetBeans plugin, JDT agent, javac agent | GitHub release assets with `.asc` signatures and `SHA256SUMS` | `publish-release.yml` on the tag |
| | JetBrains Marketplace, VS Code Marketplace / Open VSX, NetBeans Plugin Portal, Eclipse update site | by hand, [below](#ide-marketplaces) |

`publish-release.yml` runs on the tag push, in the `release` environment, built like the release
workflow of the Macstab chaos libraries: it checks the tagged commit with `--no-build-cache`, tests the
IntelliJ plugin, publishes the libraries and the Gradle plugin (`./gradlew publish`) and the Maven
plugin to GitHub Packages, signs the IDE artifacts with the release key, verifies every signature,
attaches them with `SHA256SUMS` to the GitHub release and attests the build provenance of everything it
published. A re-run of a failed release does not upload a version that is already in GitHub Packages
again; it rebuilds those artifacts (the build is reproducible) and continues with the remaining steps.

### Where users get the plugins

- **Maven plugin**: from Maven Central, where Maven looks for plugins by default; users configure
  nothing.
- **Gradle plugin**: from Maven Central, as the plugin jar plus the plugin marker
  `com.macstab.glassbox:com.macstab.glassbox.gradle.plugin`; users add `mavenCentral()` to
  `pluginManagement { repositories { ... } }` (README). Once it is also on the Gradle Plugin Portal,
  `plugins { id("com.macstab.glassbox") }` works without that line.

### One-time setup of the releasing machine

1. **Namespace and token.** On https://central.sonatype.com the namespace `com.macstab` is verified
   (DNS TXT record on macstab.com); `com.macstab.glassbox` belongs to it. Generate a **user token**
   there (*View Account -> Generate User Token*).
2. **Public key on the key servers.** Central checks every signature against a public key server:
   ```bash
   gpg --list-secret-keys --keyid-format=long          # the release key's id
   gpg --keyserver keys.openpgp.org --send-keys <KEY-ID>
   gpg --keyserver keyserver.ubuntu.com --send-keys <KEY-ID>
   ```
3. **`~/.gradle/gradle.properties`** (never committed):
   ```properties
   signing.keyId=<last 8 characters of the key id>
   signing.password=<passphrase>
   signing.secretKeyRingFile=/path/to/secring.gpg
   ossrhUsername=<token user>
   ossrhPassword=<token password>
   ```
4. **`~/.m2/settings.xml`** (never committed):
   ```xml
   <settings><servers><server>
     <id>ossrh</id><username>TOKEN-USER</username><password>TOKEN-PASSWORD</password>
   </server></servers></settings>
   ```
5. **For the Maven plugin's signature** (Bouncy Castle signer of the `release` profile), in the shell
   of the release only:
   ```bash
   export MAVEN_GPG_KEY="$(gpg --armor --export-secret-keys <KEY-ID>)"
   export MAVEN_GPG_PASSPHRASE='<passphrase>'
   ```
6. **Publish the fingerprint.** Add the release key's fingerprint to a `KEYS` file served next to the
   release artifacts, so downloaders can verify the signer identity without trusting the key servers
   alone:
   ```bash
   gpg --fingerprint <KEY-ID>
   ```
   Fingerprint: `<PLACEHOLDER: fill in the release key fingerprint>`.

### Maven Central

Every release, from the tag, after `publish-release.yml` succeeded:

Publishing to Central is gated behind `-Pglassbox.central=true` (build-logic refuses the OSSRH
publish tasks without it, to keep a plain `./gradlew publish` from ever reaching Central by accident).

```bash
git fetch --tags && git checkout X.Y.Z
./gradlew clean check

# 1. Libraries and the Gradle plugin, signed, into the Central staging area
./gradlew publishAllPublicationsToOSSRHRepository -Pglassbox.central=true

# 2. The Maven plugin, signed, into the same staging area. cleanMavenRepository removes any GlassBox
#    artifacts a previous local build left in build/m2-repo; -Dmaven.repo.local points Maven at that
#    same repository, so a stale ~/.m2 copy can never be deployed by mistake.
./gradlew :glassbox-maven-plugin:publishLibraries :glassbox-maven-plugin:cleanMavenRepository -Pglassbox.central=true
./mvnw -f glassbox-maven-plugin/pom.xml -Prelease deploy -Drevision=X.Y.Z -DskipTests -Dinvoker.skip=true \
  -Dmaven.repo.local=build/m2-repo \
  -DaltDeploymentRepository=ossrh::https://ossrh-staging-api.central.sonatype.com/service/local/staging/deploy/maven2/

# 3. Find the open staging repository's key for the verified namespace (com.macstab) - do not assume
#    it matches an artifact id such as com.macstab.glassbox.
curl -H "Authorization: Bearer $(printf '%s:%s' 'TOKEN-USER' 'TOKEN-PASSWORD' | base64)" \
  "https://ossrh-staging-api.central.sonatype.com/manual/search/repositories?ip=any&profile_id=com.macstab&state=open"

# 4. Hand the staged uploads over to the Central Portal as one deployment, using that key
curl -X POST -H "Authorization: Bearer $(printf '%s:%s' 'TOKEN-USER' 'TOKEN-PASSWORD' | base64)" \
  https://ossrh-staging-api.central.sonatype.com/manual/upload/defaultRepository/<key-from-step-3>
```

5. On https://central.sonatype.com -> *Deployments*: check the files (every jar, POM and `.asc`), then
   **Publish**. The artifacts appear on Maven Central within about 10 to 30 minutes.

Use `publishAllPublicationsToOSSRHRepository`, not `./gradlew publish`: the latter also uploads to GitHub
Packages when `gpr.user` / `gpr.token` are set, which refuses an existing version.

### Gradle Plugin Portal

Not set up yet: the build does not apply `com.gradle.plugin-publish`. Until it does, the Gradle plugin
is consumed from Maven Central. To set it up: create an account and an API key on
https://plugins.gradle.org, put `gradle.publish.key` / `gradle.publish.secret` into
`~/.gradle/gradle.properties`, apply `com.gradle.plugin-publish` in `glassbox-gradle-plugin` (website,
VCS URL, tags), then publish by hand with `./gradlew :glassbox-gradle-plugin:publishPlugins`. The first
upload of the plugin id `com.macstab.glassbox` is reviewed by the portal.

### IDE marketplaces

The signed files come from the GitHub release of the tag. Before uploading anything: confirm the
release commit is on `main` (`git merge-base --is-ancestor X.Y.Z main`) - the plugin descriptions
and READMEs link to `github.com/.../blob/main/...`, not to the tag, so a marketplace listing
published before the merge points at stale or missing pages.

- **JetBrains Marketplace**: run `./gradlew -p ide/intellij verifyPlugin` once by hand first (CI
  already ran it, but a marketplace upload is not reversible); then upload
  `glassbox-intellij-X.Y.Z.zip` at https://plugins.jetbrains.com (*Upload plugin* for the first
  version, then *Upload update*).
- **VS Code Marketplace / Open VSX**: with a personal access token of the publisher,
  `npx @vscode/vsce publish --packagePath glassbox-X.Y.Z.vsix` and
  `npx ovsx publish glassbox-X.Y.Z.vsix -p <open-vsx-token>`.
- **NetBeans Plugin Portal**: upload `com-macstab-glassbox-netbeans-X.Y.Z.nbm` at
  https://plugins.netbeans.apache.org and request verification.
- **Eclipse**: serve the content of `glassbox-eclipse-update-site-X.Y.Z.zip` as a p2 update site (for
  example on GitHub Pages under a versioned path); optionally list it on the Eclipse Marketplace.

## Required GitHub setup

| Secret | Used by | Purpose |
|---|---|---|
| `BOT_GITHUB_TOKEN` | semantic-release | push the release commit and tag, create the release, merge into develop; tags pushed with it start workflows |
| `BOT_USER_NAME`, `BOT_USER_EMAIL` | semantic-release | git identity of the merge into develop |
| `SIGNING_KEY`, `SIGNING_PASSWORD` | publishing, secrets of the `release` environment | the ASCII-armoured release key and its passphrase |

Create the `release` environment (`Settings -> Environments`) with required reviewers: a release
publish then waits for an approval, and the signing secrets are readable only there.

## Workflows

- `build.yml` (*Build & Test*) - pushes to `main`, `develop`, `feat/**`, `fix/**` and pull requests,
  in two stages on Ubuntu and Windows. Stage 1: formatting, compilation, every module's unit tests on the
  default JDK and the static checks. Stage 2 starts only when stage 1 passed, one job per part, all in
  parallel: the other JDKs (17, 21, 27, early access), the Maven 3 and Maven 4 integration tests, the
  Gradle TestKit matrix, the Eclipse integration test, the NetBeans integration test, the performance
  benchmark, the coverage thresholds, the IntelliJ plugin against IntelliJ IDEA 2026.2 and the VS Code
  extension. Nightly, to catch new early-access JDKs.
- `publish-release.yml` - on a release tag; see *Publishing*. A wrong `SIGNING_KEY` or
  `SIGNING_PASSWORD` fails the run before anything is uploaded.
- `semantic-release.yml` - after a successful *Build & Test* of a push to `main`; the release image
  is pinned by digest, and the bot token reaches git as a request header, never in a remote URL
  (`.github/scripts/back-merge.sh`).

`build.yml` and `publish-release.yml` validate the Gradle wrapper before running it; `semantic-release.yml`
never runs Gradle, so it has nothing to validate. Every workflow checks out with
`persist-credentials: false`.
