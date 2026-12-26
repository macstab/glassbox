/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.core;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.zip.ZipEntry;
import java.util.zip.ZipException;
import java.util.zip.ZipFile;
import java.util.zip.ZipOutputStream;

import org.assertj.core.groups.Tuple;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.macstab.glassbox.rules.Diagnostic;
import com.macstab.glassbox.rules.Policy;
import com.macstab.glassbox.rules.RuleId;
import com.macstab.glassbox.rules.Severity;

/**
 * GB0212: the test API and the engine of GlassBox stay out of the main code's runtime classpath and
 * out of produced archives; only the annotation library may ship.
 */
class TestApiVerifierTest {

  @TempDir Path dir;

  @Test
  void refusesTheTestApiAndEveryEngineLibraryOnTheMainRuntimeClasspath() throws IOException {
    List<Path> classpath =
        List.of(
            jar("glassbox-api-0.1.0.jar", "com/macstab/glassbox/api/GlassBoxFor.class"),
            jar("glassbox-core-0.1.0.jar", "com/macstab/glassbox/core/GlassBoxTransformer.class"),
            jar("glassbox-javac-0.1.0.jar", "com/macstab/glassbox/javac/GlassBoxPlugin.class"),
            jar("glassbox-rules-0.1.0.jar", "com/macstab/glassbox/rules/RuleId.class"),
            directory("rules-classes", "com/macstab/glassbox/rules/RuleId.class"),
            jar("glassbox-annotation-0.1.0.jar", "com/macstab/glassbox/GlassBox.class"));

    List<Diagnostic> findings = TestApiVerifier.verify(classpath, List.of(), Policy.defaults());

    assertThat(findings).allSatisfy(d -> assertThat(d.rule()).isEqualTo(RuleId.GB0212));
    assertThat(findings)
        .extracting(Diagnostic::element)
        .containsExactly(
            "glassbox-api-0.1.0.jar",
            "glassbox-core-0.1.0.jar",
            "glassbox-javac-0.1.0.jar",
            "glassbox-rules-0.1.0.jar",
            "rules-classes");
    assertThat(findings.get(0).message()).contains("test API").contains("testImplementation");
    assertThat(findings.get(1).message())
        .contains("glassbox-core is on the runtime classpath of the main code")
        .contains("engine")
        .contains("only glassbox-annotation belongs to the main code");
  }

  @Test
  void refusesArtifactsThatContainOrNestTheEngine() throws IOException {
    Path shaded =
        jar(
            "shop-1.0.0.jar",
            "com/acme/Shop.class",
            "com/macstab/glassbox/core/GlassBoxTransformer.class");
    Path boot =
        archive(
            "shop-boot-1.0.0.jar",
            Map.of(
                "BOOT-INF/classes/com/acme/Shop.class", new byte[] {1},
                "BOOT-INF/lib/glassbox-javac-0.1.0.jar", new byte[] {1},
                "BOOT-INF/lib/glassbox-javac-agent-0.1.0.jar", new byte[] {1},
                "BOOT-INF/lib/glassbox-annotation-0.1.0.jar", new byte[] {1}));
    Path war =
        archive("shop-1.0.0.war", Map.of("WEB-INF/lib/glassbox-rules-0.1.0.jar", new byte[] {1}));
    Path clean =
        jar("clean-1.0.0.jar", "com/acme/Shop.class", "com/macstab/glassbox/GlassBox.class");

    List<Diagnostic> findings =
        TestApiVerifier.verify(List.of(), List.of(shaded, boot, war, clean), Policy.defaults());

    assertThat(findings)
        .extracting(Diagnostic::element, d -> d.message().substring(0, d.message().indexOf(';')))
        .containsExactly(
            Tuple.tuple("shop-1.0.0.jar", "the artifact contains glassbox-core"),
            Tuple.tuple("shop-boot-1.0.0.jar", "the artifact contains glassbox-javac"),
            Tuple.tuple("shop-1.0.0.war", "the artifact contains glassbox-rules"));
  }

  @Test
  void refusesTheEngineInAnExecutableJarWithALaunchScriptBeforeTheZipData() throws IOException {
    byte[] script = "#!/bin/sh\nexec java -jar \"$0\" \"$@\"\n".getBytes(UTF_8);
    byte[] zip = jarBytes(Map.of("com/macstab/glassbox/core/GlassBoxTransformer.class", MAGIC));
    byte[] launchable = new byte[script.length + zip.length];
    System.arraycopy(script, 0, launchable, 0, script.length);
    System.arraycopy(zip, 0, launchable, script.length, zip.length);
    Path executable = dir.resolve("shop-1.0.0.jar");
    Files.write(executable, launchable);
    Path notAnArchive = dir.resolve("broken-1.0.0.jar");
    Files.writeString(notAnArchive, "#!/bin/sh\necho start\n");

    List<Diagnostic> findings =
        TestApiVerifier.verify(
            List.of(executable, dir.resolve("resources/main"), dir.resolve("missing-1.0.0.jar")),
            List.of(executable, notAnArchive, dir.resolve("missing-1.0.0.jar")),
            Policy.defaults());

    assertThat(findings)
        .extracting(Diagnostic::rule, Diagnostic::element)
        .containsExactly(
            Tuple.tuple(RuleId.GB0212, "shop-1.0.0.jar"),
            Tuple.tuple(RuleId.GB0212, "shop-1.0.0.jar"));
  }

  @Test
  void refusesTheEngineNestedInASpringBootWarsProvidedLibraries() throws IOException {
    Path war =
        archive(
            "shop-boot-1.0.0.war",
            Map.of(
                "WEB-INF/classes/com/acme/Shop.class", new byte[] {1},
                "WEB-INF/lib-provided/glassbox-javac-0.1.0.jar", new byte[] {1}));

    List<Diagnostic> findings = TestApiVerifier.verify(List.of(), List.of(war), Policy.defaults());

    assertThat(findings)
        .extracting(Diagnostic::element, d -> d.message().substring(0, d.message().indexOf(';')))
        .containsExactly(
            org.assertj.core.groups.Tuple.tuple(
                "shop-boot-1.0.0.war", "the artifact contains glassbox-javac"));
  }

  @Test
  void findsTheEngineInAJarNestedInAnEarOrADistributionByItsContent() throws IOException {
    byte[] engine = jarBytes(Map.of("com/macstab/glassbox/core/GlassBoxTransformer.class", MAGIC));
    byte[] api = jarBytes(Map.of("com/macstab/glassbox/api/GlassBoxFor.class", MAGIC));
    byte[] clean = jarBytes(Map.of("com/acme/Shop.class", MAGIC));
    Path ear =
        archive("shop.ear", Map.of("lib/glassbox-core-0.1.0.jar", engine, "lib/a.jar", clean));
    Path dist = archive("shop-1.0.0.zip", Map.of("shop/lib/glassbox-api-0.1.0.jar", api));
    Path renamed = archive("shop-boot-1.0.0.jar", Map.of("BOOT-INF/lib/util.jar", api));
    Path innocent = archive("clean.ear", Map.of("lib/a.jar", clean));

    List<Diagnostic> findings =
        TestApiVerifier.verify(List.of(), List.of(ear, dist, renamed, innocent), Policy.defaults());

    assertThat(findings)
        .extracting(Diagnostic::element, d -> d.message().substring(0, d.message().indexOf(';')))
        .containsExactly(
            Tuple.tuple("shop.ear", "the artifact contains glassbox-core"),
            Tuple.tuple("shop-1.0.0.zip", "the artifact contains glassbox-api"),
            Tuple.tuple("shop-boot-1.0.0.jar", "the artifact contains glassbox-api"));
  }

  @Test
  void looksIntoNestedArchivesOnlyAFewLevelsDeep() throws IOException {
    byte[] api = jarBytes(Map.of("com/macstab/glassbox/api/GlassBoxFor.class", MAGIC));
    byte[] threeDeep = api;
    for (int level = 1; level < 3; level++) {
      threeDeep = jarBytes(Map.of("lib/inner.jar", threeDeep));
    }
    byte[] fourDeep = jarBytes(Map.of("lib/inner.jar", threeDeep));
    Path found = archive("found.ear", Map.of("lib/inner.jar", threeDeep));
    Path tooDeep = archive("deep.ear", Map.of("lib/inner.jar", fourDeep));

    List<Diagnostic> findings =
        TestApiVerifier.verify(List.of(), List.of(found, tooDeep), Policy.defaults());

    assertThat(findings).extracting(Diagnostic::element).containsExactly("found.ear");
  }

  @Test
  void anUnreadableNestedArchiveCountsAsNotFound() throws IOException {
    Path ear =
        archive(
            "shop.ear",
            Map.of("lib/broken.jar", new byte[] {1, 2, 3}, "lib/empty.jar", new byte[0]));

    assertThat(TestApiVerifier.verify(List.of(), List.of(ear), Policy.defaults())).isEmpty();
  }

  @Test
  void aNestedArchiveWhoseDataIsCorruptCountsAsNotFound() throws IOException {
    byte[] inner = jarBytes(Map.of("com/macstab/glassbox/api/GlassBoxFor.class", MAGIC));
    Path ear = archive("shop.ear", Map.of("lib/glassbox-api-0.1.0.jar", inner));
    byte[] bytes = Files.readAllBytes(ear);
    ByteBuffer header = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN);
    int data = 30 + header.getShort(26) + header.getShort(28);
    // A reserved deflate block type: the entry opens, reading it fails.
    bytes[data] = 0x07;
    Files.write(ear, bytes);

    assertThat(TestApiVerifier.verify(List.of(), List.of(ear), Policy.defaults())).isEmpty();
  }

  @Test
  void aTemporaryCopyThatCannotBeWrittenFailsNamingTheCause() throws Exception {
    byte[] inner = jarBytes(Map.of("com/macstab/glassbox/api/GlassBoxFor.class", MAGIC));
    Path ear = archive("shop.ear", Map.of("lib/glassbox-api-0.1.0.jar", inner));
    // The temp directory is read once per JVM, so the check runs in a JVM of its own.
    ForkedJvm.Result result =
        ForkedJvm.run(
            List.of("-Djava.io.tmpdir=" + dir.resolve("no-such-directory")),
            TestApiVerifierTest.class,
            ear.toString());

    assertThat(result.exitCode()).isNotZero();
    assertThat(result.output())
        .contains("Cannot write the temporary copy of lib/glassbox-api-0.1.0.jar")
        .doesNotContain("Cannot read");
  }

  @Test
  void aCopyThatCannotBeOpenedForWritingFailsNamingTheEntry() throws IOException {
    Path ear = archive("shop.ear", Map.of("lib/inner.jar", new byte[] {1, 2, 3}));

    try (ZipFile zip = new ZipFile(ear.toFile())) {
      ZipEntry inner = zip.getEntry("lib/inner.jar");

      assertThatThrownBy(
              () -> TestApiVerifier.copyEntry(zip, inner, dir.resolve("missing/copy.zip")))
          .isInstanceOf(UncheckedIOException.class)
          .hasMessage(
              "Cannot write the temporary copy of lib/inner.jar (is java.io.tmpdir writable?)")
          .hasCauseInstanceOf(NoSuchFileException.class);
      Path copy = dir.resolve("copy.zip");
      assertThat(TestApiVerifier.copyEntry(zip, inner, copy)).isTrue();
      assertThat(Files.readAllBytes(copy)).containsExactly(1, 2, 3);
    }
  }

  @Test
  void anArtifactThatStartsLikeAZipButIsNoneFailsInsteadOfPassingUnchecked() throws IOException {
    Path broken = dir.resolve("shop-1.0.0.jar");
    Files.write(broken, new byte[] {'P', 'K', 3, 4, 0, 0, 0});

    assertThatThrownBy(() -> TestApiVerifier.verify(List.of(), List.of(broken), Policy.defaults()))
        .isInstanceOf(UncheckedIOException.class)
        .hasMessageStartingWith("Cannot read " + broken + ": ")
        .hasCauseInstanceOf(ZipException.class);
  }

  @Test
  void aFileThatIsNoArchiveIsNeitherAClasspathLibraryNorAnArtifact() throws IOException {
    Path notes = Files.writeString(dir.resolve("glassbox-core-notes.txt"), "no archive");

    assertThat(TestApiVerifier.verify(List.of(notes), List.of(notes), Policy.defaults())).isEmpty();
  }

  @Test
  void directoryEntriesOfAnArchiveAreNotReadAsNestedArchives() throws IOException {
    byte[] api = jarBytes(Map.of("com/macstab/glassbox/api/GlassBoxFor.class", MAGIC));
    Path ear = archive("shop.ear", Map.of("lib/", new byte[0], "lib/x.jar/", new byte[0]));
    Path withApi = archive("api.ear", Map.of("lib/", new byte[0], "lib/util.jar", api));

    assertThat(TestApiVerifier.verify(List.of(), List.of(ear, withApi), Policy.defaults()))
        .extracting(Diagnostic::element)
        .containsExactly("api.ear");
  }

  @Test
  void anAllowedTestApiIsReportedAsAWarningWithEverythingElseKept() throws IOException {
    Path api = jar("glassbox-api-0.1.0.jar", "com/macstab/glassbox/api/GlassBoxFor.class");
    List<Diagnostic> findings = TestApiVerifier.verify(List.of(api), List.of(), Policy.defaults());

    List<Diagnostic> warnings = TestApiVerifier.asWarnings(findings);

    assertThat(findings).singleElement().extracting(Diagnostic::severity).isEqualTo(Severity.ERROR);
    assertThat(warnings)
        .singleElement()
        .satisfies(w -> {
          Diagnostic error = findings.get(0);
          assertThat(w.severity()).isEqualTo(Severity.WARN);
          assertThat(w.rule()).isEqualTo(error.rule());
          assertThat(w.element()).isEqualTo(error.element());
          assertThat(w.message()).isEqualTo(error.message());
          assertThat(w.location()).isEqualTo(error.location());
        });
  }

  /** Entry point of the JVM that {@link #aTemporaryCopyThatCannotBeWrittenFailsNamingTheCause}. */
  public static void main(String[] args) {
    TestApiVerifier.verify(List.of(), List.of(Path.of(args[0])), Policy.defaults());
  }

  private static final byte[] MAGIC = {(byte) 0xCA, (byte) 0xFE};

  private static byte[] jarBytes(Map<String, byte[]> entries) throws IOException {
    ByteArrayOutputStream out = new ByteArrayOutputStream();
    try (ZipOutputStream zip = new ZipOutputStream(out)) {
      for (Map.Entry<String, byte[]> entry : new TreeMap<>(entries).entrySet()) {
        zip.putNextEntry(new ZipEntry(entry.getKey()));
        zip.write(entry.getValue());
        zip.closeEntry();
      }
    }
    return out.toByteArray();
  }

  private Path jar(String name, String... classes) throws IOException {
    Map<String, byte[]> entries = new LinkedHashMap<>();
    for (String type : classes) {
      entries.put(type, new byte[] {(byte) 0xCA, (byte) 0xFE});
    }
    return archive(name, entries);
  }

  private Path archive(String name, Map<String, byte[]> entries) throws IOException {
    Path file = dir.resolve(name);
    try (OutputStream out = Files.newOutputStream(file);
        ZipOutputStream zip = new ZipOutputStream(out)) {
      for (Map.Entry<String, byte[]> entry : new TreeMap<>(entries).entrySet()) {
        zip.putNextEntry(new ZipEntry(entry.getKey()));
        zip.write(entry.getValue());
        zip.closeEntry();
      }
    }
    return file;
  }

  private Path directory(String name, String type) throws IOException {
    Path root = dir.resolve(name);
    Path file = root.resolve(type);
    Files.createDirectories(file.getParent());
    Files.write(file, new byte[] {(byte) 0xCA, (byte) 0xFE});
    return root;
  }
}
