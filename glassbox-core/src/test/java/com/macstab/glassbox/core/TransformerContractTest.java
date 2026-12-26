/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.core;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

import org.assertj.core.groups.Tuple;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Opcodes;

import com.macstab.glassbox.core.internal.ClassFiles;
import com.macstab.glassbox.rules.Diagnostic;
import com.macstab.glassbox.rules.Json;
import com.macstab.glassbox.rules.PatternList;
import com.macstab.glassbox.rules.Policy;
import com.macstab.glassbox.rules.RuleId;

/** Input/output contract, class-file versions, policy integration and the JSON report. */
class TransformerContractTest {

  private static final Map<String, String> SIMPLE =
      Map.of(
          "com/acme/Calc.java",
          """
          package com.acme;
          import com.macstab.glassbox.GlassBox;
          public class Calc {
            @GlassBox("discount rules") private int discount(int price) { return price - 1; }
          }
          """);

  @Test
  void asmSupportsExactlyTheDocumentedMaximumVersion() {
    byte[] supported = classFile(ClassFiles.MAX_SUPPORTED_MAJOR);
    byte[] unsupported = classFile(ClassFiles.MAX_SUPPORTED_MAJOR + 1);

    new ClassReader(supported);
    assertThatThrownBy(() -> new ClassReader(unsupported))
        .isInstanceOf(IllegalArgumentException.class);
    assertThat(ClassFiles.unsupportedVersion(supported)).isEmpty();
    assertThat(ClassFiles.unsupportedVersion(unsupported))
        .hasValueSatisfying(message ->
            assertThat(message)
                .contains("major version 73 (Java 29)")
                .contains("supported maximum 72 (Java 28)"));
  }

  @Test
  void failsWithoutOutputOnAnUnknownClassFileVersion(@TempDir Path dir) throws Exception {
    Path classes = Files.createDirectories(dir.resolve("classes/com/acme"));
    Files.write(classes.resolve("Future.class"), classFile(ClassFiles.MAX_SUPPORTED_MAJOR + 1));
    Path out = dir.resolve("out");

    Report report = GlassBoxTransformer.transform(dir.resolve("classes"), out, Options.defaults());

    assertThat(report.diagnostics())
        .singleElement()
        .satisfies(d -> {
          assertThat(d.rule()).isEqualTo(RuleId.GB0303);
          assertThat(d.element()).isEqualTo("com/acme/Future.class");
        });
    assertThat(Fixtures.files(out)).isEmpty();
  }

  @Test
  void reportsATruncatedClassFileNamingItInsteadOfCrashingInTheScanner(@TempDir Path dir)
      throws Exception {
    Path classes = Files.createDirectories(dir.resolve("classes/com/acme"));
    byte[] whole = classFile(ClassFiles.MAX_SUPPORTED_MAJOR);
    Files.write(classes.resolve("Broken.class"), Arrays.copyOf(whole, 20));
    Path out = dir.resolve("out");

    Report report = GlassBoxTransformer.transform(dir.resolve("classes"), out, Options.defaults());

    assertThat(report.diagnostics())
        .singleElement()
        .satisfies(d -> {
          assertThat(d.rule()).isEqualTo(RuleId.GB0303);
          assertThat(d.element()).isEqualTo("com/acme/Broken.class");
          assertThat(d.message()).contains("malformed");
        });
    assertThat(Fixtures.files(out)).isEmpty();
  }

  @Test
  void reportsAnEmptyClassFileAsGb0303LikeAnyOtherTruncatedOne(@TempDir Path dir) throws Exception {
    Path classes = Files.createDirectories(dir.resolve("classes/com/acme"));
    // A compiler or disk failure can leave a zero-byte class file behind.
    Files.write(classes.resolve("Broken.class"), new byte[0]);
    Path out = dir.resolve("out");

    Report report = GlassBoxTransformer.transform(dir.resolve("classes"), out, Options.defaults());

    assertThat(report.diagnostics())
        .singleElement()
        .satisfies(d -> {
          assertThat(d.rule()).isEqualTo(RuleId.GB0303);
          assertThat(d.element()).isEqualTo("com/acme/Broken.class");
        });
  }

  @Test
  void opensAnOverridingMethodWhoseBridgeJavacAnnotatedToo(@TempDir Path dir) {
    // javac copies the method's annotations onto the synthetic bridge it generates.
    Path classes =
        Fixtures.compile(
            dir.resolve("main"),
            17,
            Map.of(
                "com/acme/Impl.java",
                """
                package com.acme;
                import com.macstab.glassbox.GlassBox;
                abstract class Base<T> { abstract void handle(T t); }
                public class Impl extends Base<String> {
                  @GlassBox("exercised by the test") void handle(String s) {}
                }
                """));

    Report report = GlassBoxTransformer.transform(classes, dir.resolve("out"), Options.defaults());

    assertThat(report.diagnostics()).as("findings").isEmpty();
    assertThat(report.widenings())
        .extracting(Widening::element)
        .containsExactly("com.acme.Impl.handle(java.lang.String)");
  }

  @Test
  void aRecordComponentAnnotationIsReportedOnceNotAgainOnItsImplicitAccessor(@TempDir Path dir) {
    Path classes =
        Fixtures.compile(
            dir.resolve("main"),
            17,
            Map.of(
                "com/acme/R.java",
                """
                package com.acme;
                import com.macstab.glassbox.GlassBox;
                public record R(@GlassBox(value = "exercised by the test", until = "1.0.0") String token) {}
                """));

    Report report =
        GlassBoxTransformer.transform(
            classes,
            dir.resolve("out"),
            Options.defaults().withPolicy(Policy.builder().projectVersion("1.0.0").build()));

    assertThat(report.diagnostics())
        .singleElement()
        .satisfies(d -> assertThat(d.element()).isEqualTo("com.acme.R.token"));
  }

  @Test
  void anAnnotatedExplicitRecordAccessorIsStillReported(@TempDir Path dir) {
    Path classes =
        Fixtures.compile(
            dir.resolve("main"),
            17,
            Map.of(
                "com/acme/R.java",
                """
                package com.acme;
                import com.macstab.glassbox.GlassBox;
                public record R(int count, String token) {
                  @GlassBox(value = "exercised by the test", until = "1.0.0")
                  public String token() { return token; }
                }
                """));

    Report report =
        GlassBoxTransformer.transform(
            classes,
            dir.resolve("out"),
            Options.defaults().withPolicy(Policy.builder().projectVersion("1.0.0").build()));

    assertThat(report.diagnostics()).extracting(Diagnostic::element).contains("com.acme.R.token()");
  }

  @Test
  void anExplicitRecordAccessorWithItsOwnAnnotationIsReportedEvenWhenTheComponentIsAnnotated(
      @TempDir Path dir) {
    Path classes =
        Fixtures.compile(
            dir.resolve("main"),
            17,
            Map.of(
                "com/acme/R.java",
                """
                package com.acme;
                import com.macstab.glassbox.GlassBox;
                public record R(@GlassBox("exercised by the test") String token) {
                  @GlassBox(value = "exercised by the test", until = "1.0.0")
                  public String token() { return token; }
                }
                """));

    Report report =
        GlassBoxTransformer.transform(
            classes,
            dir.resolve("out"),
            Options.defaults().withPolicy(Policy.builder().projectVersion("1.0.0").build()));

    assertThat(report.diagnostics()).extracting(Diagnostic::element).contains("com.acme.R.token()");
  }

  @Test
  void rejectsOverlappingDirectories(@TempDir Path dir) {
    Path classes = Fixtures.compile(dir.resolve("main"), 17, SIMPLE);

    assertThatThrownBy(() ->
            GlassBoxTransformer.transform(classes, classes.resolve("out"), Options.defaults()))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("must not overlap");
    assertThatThrownBy(
            () -> GlassBoxTransformer.transform(classes, classes.getParent(), Options.defaults()))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void mergesSeveralInputsAndRejectsDuplicates(@TempDir Path dir) throws Exception {
    Path java = Fixtures.compile(dir.resolve("java"), 17, SIMPLE);
    Path other = Files.createDirectories(dir.resolve("other/META-INF"));
    Files.writeString(other.resolve("notes.txt"), "resource");
    Files.write(dir.resolve("other/module-info.class"), classFile(61));
    Path out = dir.resolve("out");

    Report report =
        GlassBoxTransformer.transform(
            List.of(java, dir.resolve("other"), dir.resolve("missing")), out, Options.defaults());

    assertThat(report.hasErrors()).isFalse();
    assertThat(Fixtures.files(out))
        .containsOnlyKeys("com/acme/Calc.class", "META-INF/notes.txt", "module-info.class");
    assertThat(Files.readString(out.resolve("META-INF/notes.txt"))).isEqualTo("resource");
    assertThatThrownBy(() ->
            GlassBoxTransformer.transform(
                List.of(java, java), dir.resolve("o2"), Options.defaults()))
        .hasMessageContaining("exists in two input directories");
  }

  @Test
  void marksEveryOpenedClassInvisiblyAndNothingElse(@TempDir Path dir) throws Exception {
    Map<String, String> sources =
        Map.of(
            "com/acme/Calc.java",
            """
            package com.acme;
            import com.macstab.glassbox.GlassBox;
            public class Calc {
              @GlassBox("discount rules") private int discount(int price) { return price - 1; }
            }
            """,
            "com/acme/Plain.java",
            "package com.acme; public class Plain { void run() {} }");
    Path classes = Fixtures.compile(dir.resolve("main"), 17, sources);
    Path out = dir.resolve("out");
    Path again = dir.resolve("again");

    GlassBoxTransformer.transform(classes, out, Options.defaults());
    GlassBoxTransformer.transform(classes, again, Options.defaults());

    assertThat(invisibleAnnotations(out.resolve("com/acme/Calc.class")))
        .containsExactly("Lcom/macstab/glassbox/internal/GlassBoxOpened;");
    assertThat(invisibleAnnotations(out.resolve("com/acme/Plain.class"))).isEmpty();
    assertThat(Files.readAllBytes(out.resolve("com/acme/Calc.class")))
        .as("deterministic")
        .isEqualTo(Files.readAllBytes(again.resolve("com/acme/Calc.class")));
    assertThat(Bytecode.verify(Files.readAllBytes(out.resolve("com/acme/Calc.class")))).isEmpty();
  }

  private static List<String> invisibleAnnotations(Path classFile) throws java.io.IOException {
    org.objectweb.asm.tree.ClassNode node = new org.objectweb.asm.tree.ClassNode();
    new ClassReader(Files.readAllBytes(classFile)).accept(node, 0);
    List<String> result = new java.util.ArrayList<>();
    if (node.invisibleAnnotations != null) {
      node.invisibleAnnotations.forEach(annotation -> result.add(annotation.desc));
    }
    if (node.visibleAnnotations != null) {
      node.visibleAnnotations.forEach(annotation -> result.add("visible " + annotation.desc));
    }
    return result;
  }

  @Test
  void removesStaleOutputFiles(@TempDir Path dir) throws Exception {
    Path classes = Fixtures.compile(dir.resolve("main"), 17, SIMPLE);
    Path out = Files.createDirectories(dir.resolve("out/com/acme"));
    Files.writeString(out.resolve("Deleted.class"), "stale");

    GlassBoxTransformer.transform(classes, dir.resolve("out"), Options.defaults());

    assertThat(Fixtures.files(dir.resolve("out"))).containsOnlyKeys("com/acme/Calc.class");
  }

  @Test
  void everyOutputFileCarriesTheModificationTimeOfItsInputFile(@TempDir Path dir) throws Exception {
    Path classes = Fixtures.compile(dir.resolve("main"), 17, SIMPLE);
    Files.writeString(classes.resolve("application.properties"), "a=1");
    FileTime first = FileTime.fromMillis(1_000_000_000_000L);
    FileTime second = FileTime.fromMillis(1_100_000_000_000L);
    Path out = dir.resolve("out");
    setModified(classes, first);

    GlassBoxTransformer.transform(classes, out, Options.defaults());

    assertThat(outputFiles(out)).hasSize(2);
    for (Path file : outputFiles(out)) {
      assertThat(Files.getLastModifiedTime(file)).as("written " + file).isEqualTo(first);
    }

    // Same bytes, newer input: the kept output follows, as a build tool that compares file times
    // (the Maven compiler's change detection) must see the input change.
    setModified(classes, second);
    GlassBoxTransformer.transform(classes, out, Options.defaults());

    for (Path file : outputFiles(out)) {
      assertThat(Files.getLastModifiedTime(file)).as("kept " + file).isEqualTo(second);
    }
  }

  @Test
  void aSecondTransformRewritesOnlyWhatChangedAndDropsWhatIsGone(@TempDir Path dir)
      throws Exception {
    Path classes = Fixtures.compile(dir.resolve("main"), 17, SIMPLE);
    Files.writeString(classes.resolve("application.properties"), "a=1");
    Files.writeString(classes.resolve("gone.properties"), "x");
    Path out = dir.resolve("out");
    FileTime old = FileTime.fromMillis(1_000_000_000_000L);
    setModified(classes, old);
    GlassBoxTransformer.transform(classes, out, Options.defaults());
    Files.writeString(classes.resolve("application.properties"), "a=2");
    Files.delete(classes.resolve("gone.properties"));
    Files.createDirectories(out.resolve("stale/deep"));
    Files.writeString(out.resolve("stale/deep/Old.class"), "stale");

    GlassBoxTransformer.transform(classes, out, Options.defaults());

    assertThat(Fixtures.files(out))
        .containsOnlyKeys("com/acme/Calc.class", "application.properties");
    assertThat(Files.readString(out.resolve("application.properties"))).isEqualTo("a=2");
    assertThat(Files.getLastModifiedTime(out.resolve("com/acme/Calc.class"))).isEqualTo(old);
    assertThat(out.resolve("stale")).doesNotExist();
  }

  @Test
  void aSymbolicLinkLeftInTheOutputIsReplacedNotFollowed(@TempDir Path dir) throws Exception {
    Path classes = Fixtures.compile(dir.resolve("main"), 17, SIMPLE);
    Files.writeString(classes.resolve("application.properties"), "a=1");
    Path elsewhere = Files.writeString(dir.resolve("elsewhere.txt"), "untouched");
    Path out = Files.createDirectories(dir.resolve("out"));
    Files.createSymbolicLink(out.resolve("application.properties"), elsewhere);
    Files.createDirectories(out.resolve("com/acme"));
    Files.createSymbolicLink(out.resolve("com/acme/Calc.class"), elsewhere);

    GlassBoxTransformer.transform(classes, out, Options.defaults());

    assertThat(Files.readString(elsewhere)).isEqualTo("untouched");
    assertThat(out.resolve("application.properties"))
        .isRegularFile()
        .satisfies(file -> assertThat(Files.isSymbolicLink(file)).isFalse());
    assertThat(Files.isSymbolicLink(out.resolve("com/acme/Calc.class"))).isFalse();
    assertThat(Files.readString(out.resolve("application.properties"))).isEqualTo("a=1");
  }

  private static void setModified(Path directory, FileTime time) throws IOException {
    try (var stream = Files.walk(directory)) {
      for (Path file : stream.filter(Files::isRegularFile).toList()) {
        Files.setLastModifiedTime(file, time);
      }
    }
  }

  @Test
  void aFileTakesThePlaceOfADirectoryAndTheOtherWayRound(@TempDir Path dir) throws Exception {
    Path classes = Files.createDirectories(dir.resolve("classes"));
    Files.createDirectories(classes.resolve("a"));
    Files.writeString(classes.resolve("a/x.properties"), "1");
    Files.writeString(classes.resolve("b"), "2");
    Path out = dir.resolve("out");
    GlassBoxTransformer.transform(classes, out, Options.defaults());
    Files.delete(classes.resolve("a/x.properties"));
    Files.delete(classes.resolve("a"));
    Files.writeString(classes.resolve("a"), "3");
    Files.delete(classes.resolve("b"));
    Files.createDirectories(classes.resolve("b"));
    Files.writeString(classes.resolve("b/y.properties"), "4");

    GlassBoxTransformer.transform(classes, out, Options.defaults());

    assertThat(Fixtures.files(out)).containsOnlyKeys("a", "b/y.properties");
  }

  private static List<Path> outputFiles(Path out) throws IOException {
    try (var stream = Files.walk(out)) {
      return stream.filter(Files::isRegularFile).toList();
    }
  }

  @Test
  void appliesThePolicyDenyListsAndWritesNoOutput(@TempDir Path dir) {
    Path classes = Fixtures.compile(dir.resolve("main"), 17, SIMPLE);
    Options denied =
        Options.defaults()
            .withPolicy(
                Policy.builder().denyTargets(PatternList.of(List.of("com\\.acme\\..*"))).build());

    Report report = GlassBoxTransformer.transform(classes, dir.resolve("out"), denied);

    assertThat(report.hasErrors()).isTrue();
    assertThat(report.diagnostics()).extracting(d -> d.rule()).containsExactly(RuleId.GB0106);
    assertThat(Fixtures.files(dir.resolve("out"))).isEmpty();
  }

  @Test
  void reportsTheAttributesThePolicyRequires(@TempDir Path dir) {
    Path classes = Fixtures.compile(dir.resolve("main"), 17, SIMPLE);
    Options strict =
        Options.defaults()
            .withPolicy(Policy.builder().requiredAttributes(List.of("value", "until")).build());

    Report report = GlassBoxTransformer.transform(classes, dir.resolve("out"), strict);

    assertThat(report.hasErrors()).isTrue();
    assertThat(report.diagnostics())
        .extracting(d -> d.rule(), d -> d.message())
        .containsExactly(
            Tuple.tuple(
                RuleId.GB0113, "the project's GlassBox policy requires a version in until"));
  }

  @Test
  void appliesThePolicyDenyListToATypeLevelDeclaration(@TempDir Path dir) {
    Path classes =
        Fixtures.compile(
            dir.resolve("main"),
            17,
            Map.of(
                "com/acme/Secret.java",
                """
                package com.acme;
                import com.macstab.glassbox.GlassBox;
                @GlassBox(value = "exercised by the test", all = true)
                class Secret {
                  private int value;
                }
                """));
    Options denied =
        Options.defaults()
            .withPolicy(
                Policy.builder()
                    .denyTargets(PatternList.of(List.of("com\\.acme\\.Secret")))
                    .build());

    Report report = GlassBoxTransformer.transform(classes, dir.resolve("out"), denied);

    assertThat(report.hasErrors()).isTrue();
    assertThat(report.diagnostics()).extracting(d -> d.rule()).containsExactly(RuleId.GB0106);
    assertThat(Fixtures.files(dir.resolve("out"))).isEmpty();
  }

  @Test
  void typesTrueSkipsAnonymousInnerClassesEntriesWhileStillOpeningNamedOnes(@TempDir Path dir)
      throws IOException {
    Path classes =
        Fixtures.compile(
            dir.resolve("main"),
            17,
            Map.of(
                "com/acme/Outer.java",
                """
                package com.acme;
                import com.macstab.glassbox.GlassBox;
                @GlassBox(value = "exercised by the test", types = true)
                public class Outer {
                  private static class Hidden {}
                  Runnable r = new Runnable() { public void run() {} };
                }
                """));

    Report report = GlassBoxTransformer.transform(classes, dir.resolve("out"), Options.defaults());

    assertThat(report.hasErrors()).as(report.toJson()).isFalse();
    ClassReader hidden =
        new ClassReader(Files.readAllBytes(dir.resolve("out/com/acme/Outer$Hidden.class")));
    assertThat(hidden.getAccess() & Opcodes.ACC_PUBLIC).isNotZero();
  }

  @Test
  void appliesThePolicyDenyListToNestedTypesSelectedByTypesTrue(@TempDir Path dir) {
    Path classes =
        Fixtures.compile(
            dir.resolve("main"),
            17,
            Map.of(
                "com/acme/Outer.java",
                """
                package com.acme;
                import com.macstab.glassbox.GlassBox;
                @GlassBox(value = "exercised by the test", types = true)
                public class Outer {
                  private static class Hidden {}
                }
                """));
    Options denied =
        Options.defaults()
            .withPolicy(
                Policy.builder()
                    .denyTargets(PatternList.of(List.of("com\\.acme\\.Outer\\.Hidden")))
                    .build());

    Report report = GlassBoxTransformer.transform(classes, dir.resolve("out"), denied);

    assertThat(report.hasErrors()).isTrue();
    assertThat(report.diagnostics()).extracting(d -> d.rule()).contains(RuleId.GB0106);
    assertThat(Fixtures.files(dir.resolve("out"))).isEmpty();
  }

  @Test
  void writesADeterministicJsonReport(@TempDir Path dir) {
    Path classes = Fixtures.compile(dir.resolve("main"), 17, SIMPLE);

    Report report = GlassBoxTransformer.transform(classes, dir.resolve("out"), Options.defaults());

    @SuppressWarnings("unchecked")
    Map<String, Object> json = (Map<String, Object>) Json.parse(report.toJson());
    assertThat(json).containsEntry("format", 1L);
    assertThat(json.get("summary"))
        .isEqualTo(
            Map.of(
                "classes",
                1L,
                "rewritten",
                1L,
                "copied",
                0L,
                "widened",
                1L,
                "errors",
                0L,
                "warnings",
                0L));
    assertThat(json.get("widenings"))
        .isEqualTo(
            List.of(
                Map.of(
                    "element", "com.acme.Calc.discount(int)",
                    "kind", "METHOD",
                    "from", "private",
                    "to", "public",
                    "origin", "@GlassBox",
                    "reason", "discount rules")));
    assertThat(report.toJson()).doesNotContain(dir.toString());
  }

  private static byte[] classFile(int major) {
    ClassWriter writer = new ClassWriter(0);
    writer.visit(
        Opcodes.V17,
        Opcodes.ACC_PUBLIC | Opcodes.ACC_SUPER,
        "com/acme/Future",
        null,
        "java/lang/Object",
        null);
    writer.visitEnd();
    byte[] bytes = writer.toByteArray();
    bytes[6] = (byte) (major >>> 8);
    bytes[7] = (byte) major;
    return bytes;
  }
}
