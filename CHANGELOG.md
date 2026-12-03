# [1.1.0](https://github.com/macstab/glassbox/compare/1.0.0...1.1.0) (2026-12-03)


### Bug Fixes

* **vscode:** display the extension as GlassBox for Java ([09ae7a7](https://github.com/macstab/glassbox/commit/09ae7a7fc6d0973749784a22e03ba8ac1e638b5d))
* **vscode:** publish the extension as macstab.glassbox-java ([035d2d1](https://github.com/macstab/glassbox/commit/035d2d1ec4a3b62a7e2080630206bf8faf653e13))


### Features

* **netbeans:** publish the NBM to Maven Central as glassbox-netbeans ([b3fa15e](https://github.com/macstab/glassbox/commit/b3fa15e083c0c77ed433249d962125de1665e529))

# 1.0.0 (2026-12-02)


### Bug Fixes

* **build:** checkAll runs the check of every module, not only the root's ([25306f1](https://github.com/macstab/glassbox/commit/25306f13bed2708c3f60d7406892489ad23ab70d))
* **build:** no test task in the Maven-built module; it broke Spotless with the configuration cache ([7c71090](https://github.com/macstab/glassbox/commit/7c710900db9dfbaf5062b8cd11f4159d4d96e869))
* **ci:** coverage report with the shared hook loader, tests for the NetBeans completion and lazy fix ([700f1f3](https://github.com/macstab/glassbox/commit/700f1f37c22786f349fbc811a3dd4fdd510da4ac))
* **ci:** stage-2 jobs that ran for the first time ([4206c8e](https://github.com/macstab/glassbox/commit/4206c8e745468aac50277e1a21b1765a8497bfad))
* **ci:** Windows test failures, CodeQL findings, Spotless for the IntelliJ build ([95a1aa9](https://github.com/macstab/glassbox/commit/95a1aa9716539ecd574e70aa821d573f5ac46db2))
* **ci:** Windows unit tests, complete Javadoc, Javadoc in the unit test gate ([f9f8a14](https://github.com/macstab/glassbox/commit/f9f8a14a4cf1dbeb110a7d5b7b02cfd4dc503559))
* **core:** deny policy covers every opened type; unseal, dispatch and multi-release corrections ([2d16f5d](https://github.com/macstab/glassbox/commit/2d16f5d5c98a21354f7c2768ce8c325ca17c1e90))
* **eclipse:** stable agent location, safe eclipse.ini rewrite, setup with spaces in paths ([1b34319](https://github.com/macstab/glassbox/commit/1b34319489100331eb173c4e050a212c270d2012))
* **examples:** the examples import into Eclipse and VS Code with @GlassBox resolved ([30b24a7](https://github.com/macstab/glassbox/commit/30b24a75d1cbdbfb4867f9200422da8dfb4be403))
* **gradle:** an IDE import gets the plain test classpaths, so navigation from tests opens the sources ([1bf39b3](https://github.com/macstab/glassbox/commit/1bf39b30e92c4422c1913f582d20207eeca89778))
* **gradle:** declare the leak verification as not cached ([2065872](https://github.com/macstab/glassbox/commit/20658728195566eee9de2182d9521dc56730b44f))
* **gradle:** settings take effect in any configuration order; leak warnings on every build; copies only where their original was ([2ed015d](https://github.com/macstab/glassbox/commit/2ed015dbba76ea673648f22a0d3546e6c351ce32))
* **ide:** every editor decides test code by the build's test roots, with one cached policy reader ([e2617c6](https://github.com/macstab/glassbox/commit/e2617c6992f9ff81486e736614555a5e281cdc6c))
* **intellij:** Find Usages, the gutter icon and rename reach the tests that use an opened member ([3c8ffd6](https://github.com/macstab/glassbox/commit/3c8ffd629aeb911d5252471725e474be9f0e7e34))
* **javac-agent:** GlassBox decides with nb-javac in NetBeans ([bd4467c](https://github.com/macstab/glassbox/commit/bd4467c85672f7bbc5f96a4b2f9bb8ba2e2ab385))
* **javac-agent:** the woven javac fetches the hooks by reflection, not from a system property ([0786ecc](https://github.com/macstab/glassbox/commit/0786ecc463b305100f4e2d10905cb580c733cf97))
* **jdt:** a private member type opened with @GlassBox is visible through its enclosing type ([30b5ac9](https://github.com/macstab/glassbox/commit/30b5ac90ad34ccfe2ba7596f3414100fa259043e))
* **jdt:** Find References reaches uses of opened members in tests ([c90d887](https://github.com/macstab/glassbox/commit/c90d887cc62d4944389e21385a2a03df13c18e1b))
* **jdt:** guard the Eclipse compiler against a sealed-supertype crash ([76fc738](https://github.com/macstab/glassbox/commit/76fc738e86daf3739046f748a48859fadf846d10))
* **jdtls:** the GlassBox commands find the Java file under a root project that contains it ([b4c4af0](https://github.com/macstab/glassbox/commit/b4c4af0ba9108bc5d1f70858d16eecccffda728a))
* **jdt:** no leaked compiler state, exact test-code detection, fresh policies, safe without hooks ([e878912](https://github.com/macstab/glassbox/commit/e87891211dcf5485f846190efa045d10aeee871c))
* **jdt:** reach the hook through method handles inside OSGi ([0c69a2e](https://github.com/macstab/glassbox/commit/0c69a2ef2d1853f08fe4f8988185ab51d8d2b1e1))
* **maven:** skip, javacPlugin and allowGlassBoxInMain as documented; javac honours the opt-out ([eed6976](https://github.com/macstab/glassbox/commit/eed69760688f5317f23229c7ca42dd625cff3589))
* **netbeans:** agent setup survives spaces, uninstall and updates; fixes keep unsaved edits ([a5b820d](https://github.com/macstab/glassbox/commit/a5b820d7bfabb993753b7c905fa29fa590356275))
* **netbeans:** the fix "only for <TestClass>" writes one @GlassBox, not two ([da2d7eb](https://github.com/macstab/glassbox/commit/da2d7eb72a56cef047da39609dd7597341910ab2))
* review findings in the agents, the fix engine and the IDE integrations ([c6f7b79](https://github.com/macstab/glassbox/commit/c6f7b7941122d19cb442b79fc19067aeda06b54f))
* **rules:** a severity override can no longer silence the leak check ([fee82c5](https://github.com/macstab/glassbox/commit/fee82c523181c58b9cb9216b7b6c89378ff3e2e8))
* **vscode:** the extension page shows its banner, from the extension locally and from GitHub once released ([995a11d](https://github.com/macstab/glassbox/commit/995a11d2815f44a4bce4a86f1ac6703579362668))
* **vscode:** uses of opened members resolved on demand; reliable declaration diagnostics and agent setup ([912f38e](https://github.com/macstab/glassbox/commit/912f38e1bcd489a885523408ee9130f63e1414cc))


### Features

* allow GlassBox in the main code explicitly (allowGlassBoxInMain) ([9957693](https://github.com/macstab/glassbox/commit/9957693852813b2c4f99a55671cb4b1e567ccd63))
* **build:** the build names its test source roots in the policy, relative so the cache stays relocatable; Gradle plugin split by concern ([8486d9a](https://github.com/macstab/glassbox/commit/8486d9a4467fa02597ce701ac20e34b1e38164f8))
* **eclipse:** a code mining line above opened members with their uses in tests ([a8528da](https://github.com/macstab/glassbox/commit/a8528dafc12a944dd7d80ee0ff449521ea2e2b61))
* **eclipse:** Eclipse plugin with quick fixes, quick assist and agent setup ([e38f411](https://github.com/macstab/glassbox/commit/e38f4116b7519857b4ecd619b78b5bb8ea3f148e))
* **eclipse:** install from an update site ([068c2cb](https://github.com/macstab/glassbox/commit/068c2cb0ea6075c2a20666301c6c229069825ae5))
* **eclipse:** quick fixes and the reflection rewrite on the Eclipse DOM ([1a3e3e6](https://github.com/macstab/glassbox/commit/1a3e3e6a5fc9495906c6c9bcb2aaadb3bd48a2bc))
* export opened packages to blackbox test modules ([2626f60](https://github.com/macstab/glassbox/commit/2626f60d9545946b91a35219add17454af9d80fb))
* **ide:** declaration checks while typing in Eclipse and VS Code ([8b63bf9](https://github.com/macstab/glassbox/commit/8b63bf90c4f8e75f1a7bbe91731550f5d8103978))
* **ide:** mark opened members like IntelliJ's gutter icons ([2d580cc](https://github.com/macstab/glassbox/commit/2d580cc1726e10bc6a5417e0caa311f4fd2b132b))
* **ide:** professional plugin pages for VS Code, Eclipse and NetBeans; Macstab GmbH / Christian Schnapka as vendor ([61db8d0](https://github.com/macstab/glassbox/commit/61db8d00a2d756721abebd069afd7bac4dccc144))
* **intellij:** completion, gutter icons and the build's checks in the editor ([d7a8247](https://github.com/macstab/glassbox/commit/d7a824731ed1ca9e0c4c31f67ee5e6d328b481a8))
* **intellij:** open from completion, open for one test class only, suggested reason and risk ([c3d9b88](https://github.com/macstab/glassbox/commit/c3d9b884bbd68713dce925bb1cc3cde839152701))
* **intellij:** open members on access errors and rewrite reflection ([f814d4e](https://github.com/macstab/glassbox/commit/f814d4ec3765d9a6bbc2d49859f1ab8c578190a1))
* **intellij:** plugin logo, full description and change notes, a gutter icon of its own ([611e273](https://github.com/macstab/glassbox/commit/611e273cfa2be97dd76bc735c1c3c66142ba3761))
* **intellij:** tests may extend sealed types opened with unseal ([20e0922](https://github.com/macstab/glassbox/commit/20e09220bbc57efd860fca51974e00b2372e246c))
* **jdt:** the Eclipse compiler lets tests extend types opened with unseal ([df0c04e](https://github.com/macstab/glassbox/commit/df0c04e7f01315c050f68cab1b778000f7720811))
* keep the test API in test code (GB0212) ([327f3dc](https://github.com/macstab/glassbox/commit/327f3dce796f766f07397acfc10c9c76b673c242))
* **netbeans:** completion of members not opened yet; the fix engine is bundled in the NBM ([2cd6592](https://github.com/macstab/glassbox/commit/2cd65925c6d87f3ffae598adbd2368281bb3fa9f))
* **netbeans:** compute fixes when applied; quick fixes for interface members ([4878177](https://github.com/macstab/glassbox/commit/4878177a4eb3dcb44dc7ac04b01a0be2f6f7496a))
* **netbeans:** declaration checks while typing ([f26cff7](https://github.com/macstab/glassbox/commit/f26cff705177d013d03a6b95fc8b2adc962826ae))
* **netbeans:** javac agent for NetBeans and other javac based editors ([184098e](https://github.com/macstab/glassbox/commit/184098ea57ffc655fe07619ed86a1f4d8689a88e))
* **netbeans:** javac agent lets tests extend types opened with unseal ([11a6c06](https://github.com/macstab/glassbox/commit/11a6c062ed2b4de8eadac7ca70730b6e6a2eb0a7))
* **netbeans:** mark opened members with a glyph in the margin ([928dc8b](https://github.com/macstab/glassbox/commit/928dc8b4011529a92cf305b222680706c275ca2f))
* **netbeans:** NetBeans plugin with hints, fixes and the reflection rewrite ([f440609](https://github.com/macstab/glassbox/commit/f44060994ecf8efac808870cfa87e2455008dfc6))
* **netbeans:** the glyph of an opened member shows its uses in tests ([b573dfc](https://github.com/macstab/glassbox/commit/b573dfc1447caf184586c3558f996ccc9734bb8b))
* **netbeans:** the quick fix also offers "only for <TestClass>" with @GlassBox, as in the other IDEs ([067fcbc](https://github.com/macstab/glassbox/commit/067fcbc0ef90fe0de64fc98fa506c024e678f3ab))
* open interfaces, annotation types and private interface methods ([8beecf2](https://github.com/macstab/glassbox/commit/8beecf29d14ad280692443878a5902573241191a))
* refuse GlassBox's engine in the main code (GB0212) ([97c587f](https://github.com/macstab/glassbox/commit/97c587fbd706e361f139cbee3cf464ba9c0d77c2))
* **rules:** one rule for test code, with the build's test source roots in the policy ([59ae9d6](https://github.com/macstab/glassbox/commit/59ae9d66cc3ce692732582c6e4b8070229a82b38))
* unseal sealed classes and interfaces for tests ([e0413b5](https://github.com/macstab/glassbox/commit/e0413b56542903f9f6298124118de894e7ae191e))
* **vscode:** ask before adding the agent, for all projects or this workspace ([3ca34cd](https://github.com/macstab/glassbox/commit/3ca34cde9937fa19d4ea1ed3944830d178e58ffd))
* **vscode:** completion of members not opened yet, suggested reason and risk in the fixes ([c0d73f4](https://github.com/macstab/glassbox/commit/c0d73f436aecf8e1f68fc49f347494bce0219c26))
* **vscode:** quick fixes and the reflection rewrite as code actions ([c743e55](https://github.com/macstab/glassbox/commit/c743e55f86d14f9dcb4f1f9df0bedd27168e0d8e))

# Changelog

The project follows [Semantic Versioning](https://semver.org). semantic-release prepends an entry per release,
generated from the conventional commits ([RELEASE.md](RELEASE.md)); its changelog configuration is
`.releaserc-gradle.json` in the pinned release image (`CONFIG_FILE` in `.github/workflows/semantic-release.yml`).
The section below is written by hand and describes what the first release, 1.0.0, contains.

## Initial feature set

- `@GlassBox` for classes, records, enums, interfaces, annotation types, nested types, fields, methods and
  constructors, with `visibility`, `all`/`fields`/`methods`/`constructors`/`types`, `unseal`, access rules,
  `until` and `accept`; `@GlassBoxAudit`.
- Rule engine with stable rule ids (`GB0101` to `GB0602`), full-match regular expressions and a JSON policy.
- Bytecode transformer: access flags and `InnerClasses` entries, no frame recomputation, untouched classes
  copied byte for byte, parallel and deterministic.
- Dispatch analysis (`GB0301`) and framework analysis (`GB0302`) for Spring, Jakarta, Jackson, Micronaut, Quarkus
  and CDI.
- javac plugin: declaration checks and per-access checks of test code at the source line.
- `@GlassBoxFor` for classes of dependencies and other modules, opened in test-only copies of their jars and class
  directories (`GB0201`, `GB0203`, `GB0204`, `GB0205`, `GB0207`, `GB0304`).
- `GB0212`: the test API and the engine must stay off the main runtime classpath and out of produced archives.
- Gradle plugin (`com.macstab.glassbox`) and Maven plugin (`policy`, `transform`, `verify`, build extension) with
  leak verification of every produced archive, JaCoCo integration and JPMS support.
- IDE plugins for IntelliJ IDEA 2025.2+, Eclipse, VS Code and NetBeans: access errors removed where the build
  allows the access, completion, quick fixes, reflection rewrite, markers for opened members.
- Examples for Gradle and Maven with golden release tests; CI on JDK 17, 21, 25, 27 and early access, Gradle
  8.13, 8.14.8 and 9.9.3, Maven 3.9.16 and 4.0.0-rc-7.
