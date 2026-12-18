# Release Process

CI publishes to GitHub Packages and the GitHub release only. Maven Central and the IDE marketplaces are
published by hand from the releasing machine.

## Branching and versioning

`develop` is the default branch; it is built and tested, never released. A release is `develop` merged into
`main`. When *Build & Test* succeeds for a push to `main`,
`semantic-release.yml` reads the Conventional Commits since the last tag, picks the next version, writes it
to `gradle.properties` and `CHANGELOG.md`, commits `chore(release): X.Y.Z`, tags `X.Y.Z` (bare, no `v`) and
creates the GitHub release. `.github/scripts/back-merge.sh` then merges the tag into `develop`, which keeps
its `gradle.properties` with the released version; any other conflict fails the job for a manual merge.
The tag push starts `publish-release.yml`.

`version` in `gradle.properties` is the single version of every artifact and is written only by
semantic-release. The Maven plugin takes it as `${revision}` (`-Drevision=...`; `flatten-maven-plugin`
resolves it in the installed and deployed POM); the IntelliJ plugin and the VS Code extension read it from
`gradle.properties`. The first release is `1.0.0`: semantic-release releases `1.0.0` when no tag exists, so
there is no baseline tag. Never push a tag below it.

## Commit format

| Type | Bump | Example |
|---|---|---|
| `feat` | minor | `feat(gradle): open classes of test fixtures` |
| `fix`, `perf`, `refactor`, `chore`, `revert` | patch | `fix(javac): report GB0201 for method references` |
| a `BREAKING CHANGE:` footer | major | `BREAKING CHANGE: the access rules are renamed` as footer of any commit |
| `docs`, `test`, `build`, `ci`, `style` | none | `docs: explain @GlassBoxFor scopes` |

The release image uses the angular preset, which does not parse `type!:`; a `!` after the type does not
release a major version, only the footer does.

The authoritative rules are `/configs/.releaserc-gradle.json` in the release image, copied to `.releaserc`
by `semantic-release.yml` (`CONFIG_FILE`); the repository has no `.releaserc`. `CHANGELOG.md` is generated
from the messages and never edited by hand.

The workflow runs `.github/scripts/patch-releaserc.sh` on that copy. It adds a `@semantic-release/exec` step
(`prepare`: `.github/scripts/pin-docs-version.sh ${nextRelease.version}`) and lists `README.md`,
`docs/design/maven-classpath.md` and the builds under `examples/` as assets of the release commit, so the setup
snippets and example builds (plugin, dependency and Maven plugin versions) name the release that ships them. Nothing else of the image's configuration changes.
Edit the snippets freely; the script rewrites only the version in them.

## Signing

Every release artifact is signed with *Macstab GmbH Release Signing Key (Christian Schnapka)*, key id
`A06CFDCC`, fingerprint:

```
3DB8 8A64 3734 82B6 40F9  113B 8412 1455 A06C FDCC
```

The public key is on keys.openpgp.org and keyserver.ubuntu.com, where Maven Central looks it up. Jars,
`-sources` and `-javadoc` jars, POMs and Gradle module metadata get a `.asc` (the Gradle plugin publishes no
module metadata). `glassbox.publishing` refuses an unsigned release in every `PublishToMavenRepository` task
except `*ToLocalRepository` (*Release X.Y.Z must be signed*), before anything is uploaded.

| Where | Gradle | Maven plugin (`-Prelease`, Bouncy Castle signer) |
|---|---|---|
| releasing machine | `signing.keyId`, `signing.password`, `signing.secretKeyRingFile` in `~/.gradle/gradle.properties` | `MAVEN_GPG_KEY`, `MAVEN_GPG_PASSPHRASE` in the shell |
| `publish-release.yml` | `ORG_GRADLE_PROJECT_signingKey`, `ORG_GRADLE_PROJECT_signingPassword` from `SIGNING_KEY` / `SIGNING_PASSWORD` | the same secrets as `MAVEN_GPG_*` |

Verify a download: `gpg --verify glassbox-rules-X.Y.Z.jar.asc glassbox-rules-X.Y.Z.jar`.

## Targets

| Artifact | Target | How |
|---|---|---|
| `glassbox-annotation`, `-api`, `-rules`, `-core`, `-javac`, `glassbox-gradle-plugin` + marker, `glassbox-maven-plugin` | GitHub Packages | `publish-release.yml` |
| same, and `glassbox-netbeans` (packaging `nbm`) | Maven Central | by hand, [Maven Central](#maven-central) |
| `glassbox-gradle-plugin` | Gradle Plugin Portal | not set up, [Gradle Plugin Portal](#gradle-plugin-portal) |
| IntelliJ zip, VS Code vsix, Eclipse bundle and update site, NetBeans nbm, JDT agent, javac agent | GitHub release, with `.asc` and `SHA256SUMS` | `publish-release.yml` |
| Eclipse update site | `https://macstab.github.io/glassbox/updates/` (gh-pages: `updates/X.Y.Z/` plus a p2 composite over all versions) | `publish-release.yml`, `.github/scripts/eclipse-update-site.sh` |
| same | JetBrains Marketplace, VS Code Marketplace, Open VSX, NetBeans Plugin Portal, p2 site | by hand, [IDE marketplaces](#ide-marketplaces) |

The Gradle plugin is consumed from Central (jar plus marker
`com.macstab.glassbox:com.macstab.glassbox.gradle.plugin`) with a plain `plugins` block: the Plugin Portal forwards
requests for artifacts it does not host to Maven Central.

## Maven Central

The `OSSRH` repository exists only when `ossrhUsername` and `ossrhPassword` are set, which only the
releasing machine's `~/.gradle/gradle.properties` has: CI never publishes to Central. A Central upload
cannot be undone.

One-time setup:

1. On https://central.sonatype.com the namespace `com.macstab` is verified (DNS TXT on macstab.com). Create a
   user token: *View Account -> Generate User Token*.
2. Publish the public key:
   ```bash
   gpg --keyserver keys.openpgp.org --send-keys <KEY-ID>
   gpg --keyserver keyserver.ubuntu.com --send-keys <KEY-ID>
   ```
3. `~/.gradle/gradle.properties` (never committed):
   ```properties
   signing.keyId=A06CFDCC
   signing.password=<passphrase>
   signing.secretKeyRingFile=/path/to/secring.gpg
   ossrhUsername=<token user>
   ossrhPassword=<token password>
   ```
4. `~/.m2/settings.xml`:
   ```xml
   <settings><servers><server>
     <id>ossrh</id><username>TOKEN-USER</username><password>TOKEN-PASSWORD</password>
   </server></servers></settings>
   ```
5. Add the fingerprint (`gpg --fingerprint <KEY-ID>`) to a `KEYS` file served next to the release artifacts.

Every release, from the tag, after `publish-release.yml` succeeded, with `MAVEN_GPG_KEY="$(gpg --armor
--export-secret-keys <KEY-ID>)"` and `MAVEN_GPG_PASSPHRASE` exported in this shell only:

```bash
git fetch --tags && git checkout X.Y.Z
./gradlew clean check

# 1. Libraries and the Gradle plugin, signed, into the Central staging area
./gradlew publishAllPublicationsToOSSRHRepository

# 2. The Maven plugin, signed, into the same staging area. cleanMavenRepository removes any GlassBox
#    artifacts a previous local build left in build/m2-repo; -Dmaven.repo.local points Maven at that
#    same repository, so a stale ~/.m2 copy can never be deployed by mistake.
./gradlew :glassbox-maven-plugin:publishLibraries :glassbox-maven-plugin:cleanMavenRepository
./mvnw -f glassbox-maven-plugin/pom.xml -Prelease deploy -Drevision=X.Y.Z -DskipTests -Dinvoker.skip=true \
  -Dmaven.repo.local=build/m2-repo \
  -DaltDeploymentRepository=ossrh::https://ossrh-staging-api.central.sonatype.com/service/local/staging/deploy/maven2/

# 3. Hand everything staged over to the Central Portal as one deployment
./gradlew releaseToCentral

git checkout main
```

4. On https://central.sonatype.com -> *Deployments*, check every jar, POM and `.asc`, then *Publish*.
   Central shows the artifacts after about 10 to 30 minutes.

`releaseToCentral` (root `build.gradle.kts`) POSTs the staged deployment to the Central Portal's
`manual/upload/defaultRepository/com.macstab` endpoint; curl reads the Bearer token from stdin, not the
command line. Use `publishAllPublicationsToOSSRHRepository`, not `publish`: with `gpr.user` / `gpr.token`
set, `publish` also targets GitHub Packages, which refuses an existing version.

## Gradle Plugin Portal

Not set up: the build does not apply `com.gradle.plugin-publish`. Setup: an account and API key on
https://plugins.gradle.org, `gradle.publish.key` / `gradle.publish.secret` in `~/.gradle/gradle.properties`,
`com.gradle.plugin-publish` applied in `glassbox-gradle-plugin` (website, VCS URL, tags), then
`./gradlew :glassbox-gradle-plugin:publishPlugins` by hand. The portal reviews the first upload of
`com.macstab.glassbox`.

## IDE marketplaces

Upload the signed files of the tag's GitHub release once `git merge-base --is-ancestor X.Y.Z main` succeeds:
descriptions and READMEs link to `blob/main/...`.

| Marketplace | Procedure |
|---|---|
| JetBrains Marketplace | `./gradlew -p ide/intellij verifyPlugin`, then upload `glassbox-intellij-X.Y.Z.zip` at https://plugins.jetbrains.com |
| VS Code Marketplace | `npx @vscode/vsce publish --packagePath glassbox-X.Y.Z.vsix` (publisher token) |
| Open VSX | `npx ovsx publish glassbox-X.Y.Z.vsix -p <open-vsx-token>` |
| NetBeans Plugin Portal | lists Maven Central artifacts only: once `com.macstab.glassbox:glassbox-netbeans` is on Central, *Add plugin* at https://plugins.netbeans.apache.org with that groupId and artifactId, then request verification |
| Eclipse Marketplace | list `https://macstab.github.io/glassbox/updates/` once; `publish-release.yml` adds every release to it |

## GitHub setup

| Secret | Scope | Purpose |
|---|---|---|
| `BOT_GITHUB_TOKEN` | repository | semantic-release: release commit, tag, GitHub release, back-merge; a tag pushed with it starts workflows (one pushed with `GITHUB_TOKEN` would not) |
| `BOT_USER_NAME`, `BOT_USER_EMAIL` | repository | git identity of the back-merge |
| `SIGNING_KEY`, `SIGNING_PASSWORD` | `release` environment | ASCII-armoured release key and passphrase |

The `release` environment (*Settings -> Environments*) has required reviewers, so a publish waits for
approval and only that job reads the signing secrets. Protect `main` and `develop` with pull requests and
these required checks from `build.yml`: `DCO (Signed-off-by)`, `Unit tests (ubuntu-latest)`,
`Unit tests (windows-latest)`, the stage 2 jobs (`jdks`, `maven`, `gradle`, `eclipse` per OS, `netbeans
(ubuntu-latest)`), `Coverage thresholds`, `IntelliJ plugin`, `VS Code extension`.

## Workflows

| Workflow | Trigger | Does |
|---|---|---|
| `build.yml` (*Build & Test*) | push to `main` or `develop`, pull request into either, nightly 03:17 UTC, manual | DCO on pull requests; stage 1 (`spotlessCheck unitTests validatePlugins updateSiteVerification nbm`, Ubuntu and Windows); stage 2 in parallel: other JDKs, Maven, TestKit, Eclipse, NetBeans, performance, `coverageCheck`, IntelliJ `verifyPlugin`, VS Code. A feature branch builds once per commit, through its pull request. |
| `codeql.yml` | push to `main`, `develop`; every pull request; Mondays 06:00 UTC | CodeQL `security-and-quality`, java-kotlin, over `assemble -x test` |
| `semantic-release.yml` | successful *Build & Test* of a push to `main` in this repository | release commit, tag, GitHub release, back-merge; image pinned by digest; the bot token reaches git as an extra header, never in a remote URL |
| `publish-release.yml` | tag `X.Y.Z` | `verify` (no secrets): `check --no-build-cache`, IntelliJ tests. `publish` (`release` environment): GitHub Packages, skipping any GAV already there; IDE artifacts signed, verified, attached with `SHA256SUMS`; build provenance attested |

Every workflow validates the Gradle wrapper and checks out with `persist-credentials: false`. A re-run of
`publish-release.yml` rebuilds (reproducibly) what GitHub Packages already has, for the attestation,
instead of uploading it again.
