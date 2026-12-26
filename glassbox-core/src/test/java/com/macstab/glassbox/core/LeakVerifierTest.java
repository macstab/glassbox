/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.core;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileSystemException;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import java.util.zip.GZIPOutputStream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipException;
import java.util.zip.ZipOutputStream;

import org.assertj.core.groups.Tuple;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassVisitor;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.FieldVisitor;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;

import com.macstab.glassbox.core.internal.AccessSummary;
import com.macstab.glassbox.rules.Diagnostic;
import com.macstab.glassbox.rules.Policy;
import com.macstab.glassbox.rules.RuleId;
import com.macstab.glassbox.rules.Severity;

class LeakVerifierTest {

  private static final Map<String, String> SOURCES =
      Map.of(
          "com/acme/Calc.java",
          """
          package com.acme;
          import com.macstab.glassbox.GlassBox;
          public class Calc {
            @GlassBox("exercised by the test") private int discount(int price) { return price - 1; }
          }
          """,
          "com/acme/Plain.java",
          "package com.acme; public class Plain {}",
          "com/acme/Locked.java",
          "package com.acme; public final class Locked { final int id = 1; void run() {} }",
          "com/acme/Shape.java",
          "package com.acme; public sealed interface Shape permits Circle {}",
          "com/acme/Circle.java",
          "package com.acme; public final class Circle implements Shape {}");

  @TempDir Path dir;
  private Path classes;
  private Path transformed;
  private byte[] originalCalc;
  private byte[] openedCalc;
  private byte[] plain;
  private byte[] locked;
  private byte[] shape;

  @BeforeEach
  void transform() throws IOException {
    classes = Fixtures.compile(dir.resolve("main"), 17, SOURCES);
    transformed = dir.resolve("transformed");
    GlassBoxTransformer.transform(classes, transformed, Options.defaults());
    originalCalc = Files.readAllBytes(classes.resolve("com/acme/Calc.class"));
    openedCalc = Files.readAllBytes(transformed.resolve("com/acme/Calc.class"));
    plain = Files.readAllBytes(classes.resolve("com/acme/Plain.class"));
    locked = Files.readAllBytes(classes.resolve("com/acme/Locked.class"));
    shape = Files.readAllBytes(classes.resolve("com/acme/Shape.class"));
  }

  @Test
  void acceptsArtifactsWithTheCompilerOutput() throws IOException {
    Path main =
        jar("main.jar", Map.of("com/acme/Calc.class", originalCalc, "com/acme/Plain.class", plain));
    Path sources = jar("main-sources.jar", Map.of("com/acme/Calc.java", "x".getBytes()));

    assertThat(verify(List.of(main, sources), main)).isEmpty();
  }

  @Test
  void detectsTheOpenedClassInAnyArtifact() throws IOException {
    Path testJar = jar("main-tests.jar", Map.of("com/acme/Calc.class", openedCalc));
    Path boot = jar("app.jar", Map.of("BOOT-INF/classes/com/acme/Calc.class", openedCalc));

    List<Diagnostic> leaks = verify(List.of(testJar, boot), null);

    assertThat(leaks)
        .extracting(Diagnostic::rule, Diagnostic::element)
        .containsExactly(
            Tuple.tuple(RuleId.GB0601, "app.jar!/BOOT-INF/classes/com/acme/Calc.class"),
            Tuple.tuple(RuleId.GB0601, "main-tests.jar!/com/acme/Calc.class"));
    assertThat(leaks.get(0).message()).contains("GlassBox-opened version of com/acme/Calc.class");
  }

  @Test
  void detectsWidenedFlagsInARepackagedCopyThatLostItsMarker() throws IOException {
    byte[] repackaged = stripMarker(withSourceAttribute(openedCalc));
    Path shaded = jar("shaded.jar", Map.of("com/acme/Calc.class", repackaged));

    assertThat(verify(List.of(shaded), null))
        .singleElement()
        .extracting(Diagnostic::message)
        .asString()
        .contains("access flags wider than the compiler output");
  }

  /**
   * The opened library classes as the library transformer lays them out: {@code original/}, {@code
   * opened/}.
   */
  private Path libraryLayout(byte[] original, byte[] opened) throws IOException {
    Path libraries = dir.resolve("libraries");
    Files.createDirectories(libraries.resolve("original/com/lib"));
    Files.createDirectories(libraries.resolve("opened/com/lib"));
    Files.write(libraries.resolve("original/com/lib/Foo.class"), original);
    Files.write(libraries.resolve("opened/com/lib/Foo.class"), opened);
    return libraries;
  }

  private List<Diagnostic> verifyWithLibrary(Path libraries, List<Path> artifacts, Path main) {
    return LeakVerifier.verify(
        List.of(classes, libraries.resolve("original")),
        List.of(transformed, libraries.resolve("opened")),
        artifacts,
        main,
        Policy.defaults());
  }

  private byte[] compileLibraryFoo(String name, String source) throws IOException {
    Path out = Fixtures.compile(dir.resolve(name), 17, Map.of("com/lib/Foo.java", source));
    return Files.readAllBytes(out.resolve("com/lib/Foo.class"));
  }

  private byte[] openLibraryFoo(byte[] original) throws IOException {
    Path in = dir.resolve("lib-in");
    Files.createDirectories(in.resolve("com/lib"));
    Files.write(in.resolve("com/lib/Foo.class"), original);
    Path out = dir.resolve("lib-out");
    GlassBoxTransformer.transform(in, out, Options.defaults());
    return Files.readAllBytes(out.resolve("com/lib/Foo.class"));
  }

  private static final String FOO_11 =
      """
      package com.lib;
      import com.macstab.glassbox.GlassBox;
      public class Foo { @GlassBox("t") int m() { return 1; } }
      """;
  private static final String FOO_10 =
      "package com.lib; public class Foo { public int m() { return 1; } }";

  private static final String FOO_12 =
      """
      package com.lib;
      import com.macstab.glassbox.GlassBox;
      public class Foo { @GlassBox("t") int m() { return 2; } }
      """;

  @Test
  void aDifferentVersionOfAnOpenedLibraryClassWithWiderAccessIsOnlyWarnedAbout()
      throws IOException {
    byte[] foo11 = compileLibraryFoo("lib11", FOO_11);
    byte[] foo10 = compileLibraryFoo("lib10", FOO_10);
    Path libraries = libraryLayout(foo11, openLibraryFoo(foo11));
    Path fat = jar("app.jar", Map.of("com/lib/Foo.class", foo10));
    Path boot =
        jar(
            "boot.jar",
            Map.of(
                "BOOT-INF/lib/lib.jar",
                Files.readAllBytes(jar("lib.jar", Map.of("com/lib/Foo.class", foo10)))));

    List<Diagnostic> findings = verifyWithLibrary(libraries, List.of(fat, boot), fat);

    assertThat(findings)
        .extracting(Diagnostic::rule, Diagnostic::severity)
        .containsExactly(
            Tuple.tuple(RuleId.GB0604, Severity.WARN), Tuple.tuple(RuleId.GB0604, Severity.WARN));
    assertThat(findings.get(0).element()).isEqualTo("app.jar!/com/lib/Foo.class");
    assertThat(findings.get(1).element())
        .isEqualTo("boot.jar!/BOOT-INF/lib/lib.jar!/com/lib/Foo.class");
    assertThat(findings.get(0).message())
        .contains("packs a different version of com.lib.Foo than the tests use")
        .contains("wider access than the test version")
        .contains("could also be a leak");
  }

  @Test
  void aChangedMethodBodyOrMemberOfAnOpenedCopyWithWiderAccessIsOnlyWarnedAbout()
      throws IOException {
    byte[] foo11 = compileLibraryFoo("lib11", FOO_11);
    Path libraries = libraryLayout(foo11, openLibraryFoo(foo11));
    byte[] otherBody = stripMarker(openLibraryFoo(compileLibraryFoo("lib12", FOO_12)));
    byte[] extraMember = addField(stripMarker(openLibraryFoo(foo11)));
    Path body = jar("body.jar", Map.of("com/lib/Foo.class", otherBody));
    Path member = jar("member.jar", Map.of("com/lib/Foo.class", extraMember));

    assertThat(verifyWithLibrary(libraries, List.of(body, member), null))
        .extracting(Diagnostic::rule)
        .containsExactly(RuleId.GB0604, RuleId.GB0604);
  }

  @Test
  void aDifferentVersionThatIsNotWiderIsNotReported() throws IOException {
    byte[] foo11 = compileLibraryFoo("lib11", FOO_11);
    Path libraries = libraryLayout(foo11, openLibraryFoo(foo11));
    Path sameClass = jar("same.jar", Map.of("com/lib/Foo.class", foo11));
    Path extraMember = jar("member.jar", Map.of("com/lib/Foo.class", addField(foo11)));
    Path dropped = jar("dropped.jar", Map.of("com/lib/Foo.class", dropMethod(foo11, "m()I")));

    assertThat(verifyWithLibrary(libraries, List.of(sameClass, extraMember, dropped), null))
        .isEmpty();
  }

  @Test
  void theOpenedCopyOfALibraryClassIsReportedWithAndWithoutItsMarker() throws IOException {
    byte[] foo11 = compileLibraryFoo("lib11", FOO_11);
    byte[] opened = openLibraryFoo(foo11);
    Path libraries = libraryLayout(foo11, opened);
    Path exact = jar("exact.jar", Map.of("com/lib/Foo.class", opened));
    Path marked = jar("marked.jar", Map.of("com/lib/Foo.class", withSourceAttribute(opened)));
    Path unmarked = jar("unmarked.jar", Map.of("com/lib/Foo.class", stripMarker(opened)));
    Path noDebug = jar("nodebug.jar", Map.of("com/lib/Foo.class", stripDebug(stripMarker(opened))));
    Path nested =
        jar(
            "boot.jar",
            Map.of(
                "BOOT-INF/lib/lib.jar",
                Files.readAllBytes(
                    jar("lib.jar", Map.of("com/lib/Foo.class", stripMarker(opened))))));

    assertThat(
            verifyWithLibrary(libraries, List.of(exact, marked, unmarked, noDebug, nested), null))
        .extracting(Diagnostic::rule)
        .containsOnly(RuleId.GB0601)
        .hasSize(5);
  }

  @Test
  void aMainClassRewrittenByAPackagingToolWithoutWideningAccessIsAccepted() throws IOException {
    Path main = jar("main.jar", Map.of("com/acme/Plain.class", withSourceAttribute(plain)));

    assertThat(verify(List.of(main), main)).isEmpty();
  }

  @Test
  void aMainClassRelocatedByAPackagingToolWithoutWideningAccessIsAccepted() throws IOException {
    Path main = jar("main.jar", Map.of("shaded/Locked.class", relocate(locked, "shaded/Locked")));

    assertThat(verify(List.of(main), main)).isEmpty();
  }

  @Test
  void aMainClassThatGrantsMoreAccessThanTheCompilerOutputIsReported() throws IOException {
    Path main = jar("main.jar", Map.of("com/acme/Locked.class", rewrite(locked, new Widen())));

    assertThat(verify(List.of(main), main))
        .singleElement()
        .extracting(Diagnostic::message)
        .asString()
        .startsWith(LeakVerifier.MAIN_ARTIFACT_WIDENED)
        .contains("com/acme/Locked.class");
  }

  @Test
  void aMainClassThatLostFinalIsReported() throws IOException {
    Path main = jar("main.jar", Map.of("com/acme/Locked.class", rewrite(locked, new DropFinal())));

    assertThat(verify(List.of(main), main))
        .singleElement()
        .extracting(Diagnostic::message)
        .asString()
        .startsWith(LeakVerifier.MAIN_ARTIFACT_WIDENED);
  }

  @Test
  void aMainClassThatLostItsPermittedSubclassesIsReported() throws IOException {
    Path main = jar("main.jar", Map.of("com/acme/Shape.class", rewrite(shape, new Unseal())));

    assertThat(verify(List.of(main), main))
        .singleElement()
        .extracting(Diagnostic::message)
        .asString()
        .startsWith(LeakVerifier.MAIN_ARTIFACT_WIDENED);
  }

  @Test
  void aRelocatedMainClassThatGrantsMoreAccessThanTheCompilerOutputIsReported() throws IOException {
    byte[] relocatedWidened = relocate(rewrite(locked, new Widen()), "shaded/Locked");
    Path main = jar("main.jar", Map.of("shaded/Locked.class", relocatedWidened));

    assertThat(verify(List.of(main), main))
        .singleElement()
        .extracting(Diagnostic::message)
        .asString()
        .startsWith(LeakVerifier.MAIN_ARTIFACT_WIDENED);
  }

  @Test
  void aWidenedClassOutsideTheMainArtifactIsNotReportedWhenNothingWasOpenedInIt()
      throws IOException {
    Path other = jar("other.jar", Map.of("com/acme/Locked.class", rewrite(locked, new Widen())));

    assertThat(verify(List.of(other), null)).isEmpty();
  }

  @Test
  void theHeaderOfAMainArtifactFindingDoesNotClaimThatOpenedClassesLeaked() {
    Diagnostic widened =
        new Diagnostic(
            RuleId.GB0601,
            Severity.ERROR,
            "main.jar!/A.class",
            LeakVerifier.MAIN_ARTIFACT_WIDENED + "A");
    Diagnostic opened =
        new Diagnostic(RuleId.GB0601, Severity.ERROR, "t.jar!/B.class", "contains the opened B");

    assertThat(LeakVerifier.describeFindings(List.of(widened)))
        .singleElement()
        .asString()
        .startsWith("GlassBox: the main artifact grants more access than the compiler output:")
        .doesNotContain("opened classes leaked");
    assertThat(LeakVerifier.describeFindings(List.of(opened)))
        .singleElement()
        .asString()
        .startsWith("GlassBox: opened classes leaked into produced artifacts:");
    assertThat(LeakVerifier.describeFindings(List.of(widened, opened))).hasSize(2);
    Diagnostic version =
        new Diagnostic(RuleId.GB0604, Severity.WARN, "t.jar!/C.class", "a different version");
    assertThat(LeakVerifier.describeFindings(List.of(version)))
        .singleElement()
        .asString()
        .startsWith("GlassBox: the archive packs another version of a class than the tests use:")
        .doesNotContain("opened classes leaked");
    assertThat(LeakVerifier.describeFindings(List.of(widened, opened, version))).hasSize(3);
    assertThat(LeakVerifier.describeFindings(List.of())).isEmpty();
  }

  @Test
  void packagingToolsMayRewriteTheModuleDescriptor() throws IOException {
    Path module = Files.createDirectories(classes).resolve("module-info.class");
    Files.write(module, new byte[] {1, 2, 3});
    Path main = jar("main.jar", Map.of("module-info.class", new byte[] {1, 2, 3, 4}));

    assertThat(verify(List.of(main), main)).isEmpty();
  }

  @Test
  void reportsContainersThatAreNoZipArchivesAsNotChecked() throws IOException {
    Path tarGz = dir.resolve("app.tar.gz");
    try (OutputStream out = new GZIPOutputStream(Files.newOutputStream(tarGz))) {
      out.write(new byte[512]);
    }

    assertThat(LeakVerifier.isArchive(tarGz)).isFalse();
    assertThat(verify(List.of(tarGz), null))
        .singleElement()
        .extracting(Diagnostic::rule, Diagnostic::element)
        .containsExactly(RuleId.GB0603, "app.tar.gz");
    assertThat(verify(List.of(tarGz), null))
        .singleElement()
        .extracting(Diagnostic::message)
        .asString()
        .contains("(only zip-based jar, war, ear, rar, jmod and zip are read)");
  }

  @Test
  void skipsFilesThatCannotHoldClasses() throws IOException {
    Path pom = dir.resolve("consumer.pom");
    Files.writeString(pom, "<project/>");
    Path signature = dir.resolve("main.jar.asc");
    Files.writeString(signature, "-----BEGIN PGP SIGNATURE-----");

    assertThat(LeakVerifier.isArchive(pom)).isFalse();
    assertThat(LeakVerifier.isArchive(jar("x.jar", Map.of("a.txt", new byte[0])))).isTrue();
    assertThat(verify(List.of(pom, signature), pom)).isEmpty();
  }

  @Test
  void missingArtifactsAreStillSkippedSilently() {
    Path missing = dir.resolve("does-not-exist.jar");

    assertThat(verify(List.of(missing), null)).isEmpty();
  }

  @Test
  void detectsOpenedBytesUnderAnUnexpectedPath() throws IOException {
    Path shaded = jar("x.jar", Map.of("shaded/com/acme/Calc.class", openedCalc));

    List<Diagnostic> leaks = verify(List.of(shaded), null);

    assertThat(leaks)
        .singleElement()
        .extracting(Diagnostic::element)
        .isEqualTo("x.jar!/shaded/com/acme/Calc.class");
    assertThat(leaks.get(0).message()).contains("GlassBox-opened version of com/acme/Calc.class");
  }

  @Test
  void acceptsTheVersionedClassesOfAMultiReleaseCompilerOutput() throws IOException {
    byte[] versioned = withSourceAttribute(originalCalc);
    Path versionedClass =
        Files.createDirectories(classes.resolve("META-INF/versions/11/com/acme"))
            .resolve("Calc.class");
    Files.write(versionedClass, versioned);
    Path main =
        jar(
            "main.jar",
            Map.of(
                "com/acme/Calc.class",
                originalCalc,
                "META-INF/versions/11/com/acme/Calc.class",
                versioned));

    assertThat(verify(List.of(main), main)).isEmpty();
  }

  @Test
  void detectsAWidenedCopyUnderAMultiReleasePrefix() throws IOException {
    Path main =
        jar(
            "main.jar",
            Map.of(
                "META-INF/versions/11/com/acme/Calc.class",
                stripMarker(withSourceAttribute(openedCalc))));

    assertThat(verify(List.of(main), main))
        .singleElement()
        .extracting(Diagnostic::message)
        .asString()
        .contains("access flags wider than the compiler output");
  }

  @Test
  void recursesIntoNestedArchives() throws IOException {
    Path inner = jar("inner.jar", Map.of("com/acme/Calc.class", openedCalc));
    Path outer = jar("outer.jar", Map.of("BOOT-INF/lib/inner.jar", Files.readAllBytes(inner)));

    List<Diagnostic> leaks = verify(List.of(outer), null);

    assertThat(leaks)
        .singleElement()
        .extracting(Diagnostic::element)
        .isEqualTo("outer.jar!/BOOT-INF/lib/inner.jar!/com/acme/Calc.class");
  }

  @Test
  void anUnreadableNestedArchiveIsReportedAsNotCheckedAndVerificationContinues()
      throws IOException {
    Path inner = jar("inner.jar", Map.of("com/acme/Calc.class", openedCalc));
    Path outer =
        jar(
            "outer.jar",
            Map.of(
                "BOOT-INF/lib/garbage.jar", zipEntryWithStoredDataDescriptor(),
                "BOOT-INF/lib/inner.jar", Files.readAllBytes(inner)));

    List<Diagnostic> leaks = verify(List.of(outer), null);

    assertThat(leaks)
        .extracting(Diagnostic::rule, Diagnostic::element)
        .containsExactlyInAnyOrder(
            Tuple.tuple(RuleId.GB0603, "outer.jar!/BOOT-INF/lib/garbage.jar"),
            Tuple.tuple(RuleId.GB0601, "outer.jar!/BOOT-INF/lib/inner.jar!/com/acme/Calc.class"));
  }

  /**
   * Raw zip bytes {@link ZipOutputStream} never writes: a {@code STORED} entry whose general
   * purpose flag claims a trailing data descriptor, which {@link java.util.zip.ZipInputStream}
   * refuses with a {@link java.util.zip.ZipException} ("only DEFLATED entries can have EXT
   * descriptor"), the way a hand-rolled or corrupted packer sometimes writes a jar.
   */
  private static byte[] zipEntryWithStoredDataDescriptor() {
    ByteArrayOutputStream out = new ByteArrayOutputStream();
    writeLE32(out, 0x04034b50); // local file header signature
    writeLE16(out, 20); // version needed to extract
    writeLE16(out, 0x08); // general purpose flag: bit 3, a trailing data descriptor
    writeLE16(out, 0); // method: STORED
    writeLE16(out, 0); // last mod time
    writeLE16(out, 0); // last mod date
    writeLE32(out, 0); // crc-32
    writeLE32(out, 0); // compressed size
    writeLE32(out, 0); // uncompressed size
    byte[] name = "t.bin".getBytes();
    writeLE16(out, name.length);
    writeLE16(out, 0); // extra field length
    out.writeBytes(name);
    out.writeBytes(new byte[] {1, 2, 3, 4});
    writeLE32(out, 0x08074b50); // data descriptor signature
    writeLE32(out, 0); // crc-32
    writeLE32(out, 4); // compressed size
    writeLE32(out, 4); // uncompressed size
    return out.toByteArray();
  }

  private static void writeLE16(ByteArrayOutputStream out, int value) {
    out.write(value & 0xFF);
    out.write((value >> 8) & 0xFF);
  }

  private static void writeLE32(ByteArrayOutputStream out, int value) {
    out.write(value & 0xFF);
    out.write((value >> 8) & 0xFF);
    out.write((value >> 16) & 0xFF);
    out.write((value >> 24) & 0xFF);
  }

  @Test
  void aLaunchScriptPrefixedNestedArchiveIsStillRead() throws IOException {
    byte[] innerZip =
        Files.readAllBytes(jar("inner.jar", Map.of("com/acme/Calc.class", openedCalc)));
    byte[] prefixed = new byte[300 + innerZip.length];
    byte[] script = "#!/bin/sh\nexec java -jar \"$0\" \"$@\"\n".getBytes(StandardCharsets.UTF_8);
    for (int i = 0; i < 300; i++) {
      prefixed[i] = script[i % script.length];
    }
    System.arraycopy(innerZip, 0, prefixed, 300, innerZip.length);
    Path outer = jar("outer.jar", Map.of("BOOT-INF/lib/inner.jar", prefixed));

    List<Diagnostic> leaks = verify(List.of(outer), null);

    assertThat(leaks)
        .extracting(Diagnostic::rule, Diagnostic::element)
        .containsExactly(
            Tuple.tuple(RuleId.GB0601, "outer.jar!/BOOT-INF/lib/inner.jar!/com/acme/Calc.class"));
  }

  @Test
  void aLaunchScriptPrefixedTopLevelJarContainingAnOpenedClassIsDetected() throws IOException {
    byte[] zipBytes =
        Files.readAllBytes(jar("plain.zip", Map.of("com/acme/Calc.class", openedCalc)));
    byte[] prefixed = new byte[300 + zipBytes.length];
    byte[] script = "#!/bin/sh\nexec java -jar \"$0\" \"$@\"\n".getBytes(StandardCharsets.UTF_8);
    for (int i = 0; i < 300; i++) {
      prefixed[i] = script[i % script.length];
    }
    System.arraycopy(zipBytes, 0, prefixed, 300, zipBytes.length);
    Path executable = dir.resolve("app.jar");
    Files.write(executable, prefixed);

    assertThat(LeakVerifier.isArchive(executable)).isFalse();

    List<Diagnostic> leaks = verify(List.of(executable), null);

    assertThat(leaks)
        .extracting(Diagnostic::rule, Diagnostic::element)
        .containsExactly(Tuple.tuple(RuleId.GB0601, "app.jar!/com/acme/Calc.class"));
  }

  @Test
  void aCorruptEntryInAPlainArchiveFailsTheBuild() throws IOException {
    byte[] data = Files.readAllBytes(classes.resolve("com/acme/Plain.class"));
    Path corrupt = corruptJar("app.jar", "com/acme/Plain.class", data);

    assertThat(LeakVerifier.isArchive(corrupt)).isTrue();
    assertThatThrownBy(() -> verify(List.of(corrupt), null))
        .isInstanceOf(UncheckedIOException.class);
  }

  @Test
  void aTruncatedArchiveFailsTheBuildNamingTheCause() throws IOException {
    byte[] data = Files.readAllBytes(classes.resolve("com/acme/Plain.class"));
    byte[] whole = Files.readAllBytes(jar("app.jar", Map.of("com/acme/Plain.class", data)));
    Path truncated = dir.resolve("truncated.jar");
    Files.write(truncated, Arrays.copyOf(whole, whole.length / 2));

    assertThatThrownBy(() -> verify(List.of(truncated), null))
        .isInstanceOf(UncheckedIOException.class)
        .satisfies(e ->
            assertThat(e)
                .hasMessage(
                    "Cannot read the artifact " + truncated + ": " + e.getCause().getMessage())
                .hasCauseInstanceOf(ZipException.class));
  }

  @Test
  void theReasonOfAFailureNeitherRepeatsThePathNorReadsNull() {
    assertThat(LeakVerifier.reasonOf(new ZipException("zip END header not found")))
        .isEqualTo("zip END header not found");
    assertThat(
            LeakVerifier.reasonOf(new FileSystemException("/a/b.jar", null, "Permission denied")))
        .isEqualTo("Permission denied");
    assertThat(LeakVerifier.reasonOf(new NoSuchFileException("/a/b.jar")))
        .isEqualTo("NoSuchFileException");
    assertThat(LeakVerifier.reasonOf(new IOException())).isEqualTo("IOException");
    assertThat(LeakVerifier.reasonOf(new IllegalStateException()))
        .isEqualTo("IllegalStateException");
  }

  @Test
  void aCorruptEntryInALaunchScriptPrefixedArchiveAlsoFailsTheBuild() throws IOException {
    // Unlike a corrupt entry that the archive never even opens as a zip, a mid-scan failure after
    // the central directory was read fine must fail the build the same way a plain jar would, not
    // be downgraded to "not checked".
    byte[] data = Files.readAllBytes(classes.resolve("com/acme/Plain.class"));
    byte[] zipBytes = Files.readAllBytes(corruptJar("plain.zip", "com/acme/Plain.class", data));
    byte[] prefixed = new byte[300 + zipBytes.length];
    byte[] script = "#!/bin/sh\nexec java -jar \"$0\" \"$@\"\n".getBytes(StandardCharsets.UTF_8);
    for (int i = 0; i < 300; i++) {
      prefixed[i] = script[i % script.length];
    }
    System.arraycopy(zipBytes, 0, prefixed, 300, zipBytes.length);
    Path executable = dir.resolve("app.jar");
    Files.write(executable, prefixed);

    assertThat(LeakVerifier.isArchive(executable)).isFalse();
    assertThatThrownBy(() -> verify(List.of(executable), null))
        .isInstanceOf(UncheckedIOException.class);
  }

  @Test
  void aClassEntryThatCannotBeReadIsReportedAsNotCheckedAndVerificationContinues()
      throws IOException {
    byte[] tooNew = plain.clone();
    tooNew[6] = 0;
    tooNew[7] = 74;
    byte[] truncated = Arrays.copyOf(plain, 20);
    Path main =
        jar(
            "main.jar",
            Map.of(
                "com/acme/TooNew.class", tooNew,
                "com/acme/Truncated.class", truncated,
                "com/acme/Calc.class", openedCalc));

    assertThat(verify(List.of(main), null))
        .extracting(Diagnostic::rule, Diagnostic::element)
        .containsExactlyInAnyOrder(
            Tuple.tuple(RuleId.GB0603, "main.jar!/com/acme/TooNew.class"),
            Tuple.tuple(RuleId.GB0603, "main.jar!/com/acme/Truncated.class"),
            Tuple.tuple(RuleId.GB0601, "main.jar!/com/acme/Calc.class"));

    assertThat(verify(List.of(main), null))
        .filteredOn(d -> d.rule() == RuleId.GB0603)
        .extracting(Diagnostic::message)
        .noneMatch(message -> message.contains("(null)"));
  }

  @Test
  void aClassWhoseCodeCannotBeFingerprintedIsReportedAsNotCheckedAndVerificationContinues()
      throws IOException {
    byte[] broken = withNegativeSwitchTable(shadedCalcWithASwitch());
    assertThatThrownBy(() -> AccessSummary.codeShape(broken))
        .isInstanceOf(NegativeArraySizeException.class);
    Path main = jar("main.jar", Map.of("com/shaded/Calc.class", broken));
    Path other = jar("other.jar", Map.of("com/acme/Calc.class", openedCalc));

    assertThat(verify(List.of(main, other), main))
        .extracting(Diagnostic::rule, Diagnostic::element)
        .containsExactlyInAnyOrder(
            Tuple.tuple(RuleId.GB0603, "main.jar!/com/shaded/Calc.class"),
            Tuple.tuple(RuleId.GB0601, "other.jar!/com/acme/Calc.class"));
  }

  /** A class that looks like a relocated {@code Calc}: the same name and members. */
  private byte[] shadedCalcWithASwitch() throws IOException {
    Path shaded =
        Fixtures.compile(
            dir.resolve("shaded"),
            17,
            Map.of(
                "com/shaded/Calc.java",
                """
                package com.shaded;
                public class Calc {
                  private int discount(int price) {
                    switch (price) {
                      case 0: return 1;
                      case 1: return 2;
                      case 2: return 3;
                      default: return price - 1;
                    }
                  }
                }
                """));
    return Files.readAllBytes(shaded.resolve("com/shaded/Calc.class"));
  }

  /** Turns the {@code tableswitch} of a class into one whose high bound is below its low bound. */
  private static byte[] withNegativeSwitchTable(byte[] classFile) {
    byte[] copy = classFile.clone();
    for (int i = 0; i < copy.length; i++) {
      if ((copy[i] & 0xFF) != 0xAA) {
        continue;
      }
      for (int pad = 0; pad < 4; pad++) {
        int low = i + 1 + pad + 4;
        if (low + 8 <= copy.length && intAt(copy, low) == 0 && intAt(copy, low + 4) == 2) {
          copy[low + 4] = (byte) 0xFF;
          copy[low + 5] = (byte) 0xFF;
          copy[low + 6] = (byte) 0xFF;
          copy[low + 7] = (byte) 0xF0;
          return copy;
        }
      }
    }
    throw new AssertionError("no tableswitch found");
  }

  private static int intAt(byte[] bytes, int offset) {
    return ((bytes[offset] & 0xFF) << 24)
        | ((bytes[offset + 1] & 0xFF) << 16)
        | ((bytes[offset + 2] & 0xFF) << 8)
        | (bytes[offset + 3] & 0xFF);
  }

  @Test
  void aTopLevelFileNamedJarButNotAZipAtAllIsReportedAsNotChecked() throws IOException {
    Path garbage = dir.resolve("app.jar");
    Files.writeString(garbage, "not a zip at all");

    assertThat(LeakVerifier.isArchive(garbage)).isFalse();

    List<Diagnostic> leaks = verify(List.of(garbage), null);

    assertThat(leaks)
        .extracting(Diagnostic::rule, Diagnostic::element)
        .containsExactly(Tuple.tuple(RuleId.GB0603, "app.jar"));
    assertThat(leaks.get(0).message())
        .contains("(only zip-based jar, war, ear, rar, jmod and zip are read)");
  }

  @Test
  void aNestedArchiveNamedJarButNotAZipAtAllIsReportedAsNotChecked() throws IOException {
    Path outer =
        jar(
            "outer.jar",
            Map.of(
                "BOOT-INF/lib/garbage.jar", "not a zip at all".getBytes(StandardCharsets.UTF_8)));

    List<Diagnostic> leaks = verify(List.of(outer), null);

    assertThat(leaks)
        .extracting(Diagnostic::rule, Diagnostic::element)
        .containsExactly(Tuple.tuple(RuleId.GB0603, "outer.jar!/BOOT-INF/lib/garbage.jar"));
  }

  @Test
  void aNestedArchiveDeeperThanTheLimitIsReportedAsNotCheckedAndNotDescendedInto()
      throws IOException {
    // MAX_NESTING_DEPTH is 8; level9.jar is the first one the depth check rejects, so its
    // opened class must never surface as a leak.
    byte[] level = Files.readAllBytes(jar("level9.jar", Map.of("com/acme/Calc.class", openedCalc)));
    for (int i = 8; i >= 1; i--) {
      level =
          Files.readAllBytes(jar("level" + i + ".jar", Map.of("level" + (i + 1) + ".jar", level)));
    }
    Path outer = jar("outer.jar", Map.of("level1.jar", level));

    List<Diagnostic> leaks = verify(List.of(outer), null);

    assertThat(leaks)
        .extracting(Diagnostic::rule, Diagnostic::element)
        .containsExactly(
            Tuple.tuple(
                RuleId.GB0603,
                "outer.jar!/level1.jar!/level2.jar!/level3.jar!/level4.jar!/level5.jar!/level6.jar"
                    + "!/level7.jar!/level8.jar!/level9.jar"));
  }

  @Test
  void nestedArchivesWithoutLeaksStayClean() throws IOException {
    Path inner = jar("inner.jar", Map.of("com/acme/Plain.class", plain));
    Path outer = jar("outer.jar", Map.of("BOOT-INF/lib/inner.jar", Files.readAllBytes(inner)));

    assertThat(verify(List.of(outer), null)).isEmpty();
  }

  @Test
  void detectsARelocatedCopyWithWidenedAccessThatLostItsMarker() throws IOException {
    byte[] relocated = stripMarker(relocate(openedCalc, "shaded/com/acme/Calc"));
    Path shaded = jar("shaded.jar", Map.of("shaded/com/acme/Calc.class", relocated));

    assertThat(verify(List.of(shaded), null))
        .singleElement()
        .extracting(Diagnostic::message)
        .asString()
        .contains("access flags wider than the compiler output");
  }

  @Test
  void doesNotFlagARelocatedCopyOfTheOriginalClass() throws IOException {
    byte[] relocated = relocate(originalCalc, "shaded/com/acme/Calc");
    Path shaded = jar("shaded.jar", Map.of("shaded/com/acme/Calc.class", relocated));

    assertThat(verify(List.of(shaded), null)).isEmpty();
  }

  @Test
  void doesNotFlagAnUnrelatedClassWithTheSameSimpleName() throws IOException {
    Path otherClasses =
        Fixtures.compile(
            dir.resolve("other"),
            17,
            Map.of("other/Calc.java", "package other; public class Calc { void run() {} }"));
    byte[] otherCalc = Files.readAllBytes(otherClasses.resolve("other/Calc.class"));
    Path jar = jar("other.jar", Map.of("other/Calc.class", otherCalc));

    assertThat(verify(List.of(jar), null)).isEmpty();
  }

  @Test
  void stripsTheWebInfClassesRootToo() throws IOException {
    Path war = jar("app.war", Map.of("WEB-INF/classes/com/acme/Calc.class", openedCalc));

    assertThat(verify(List.of(war), null))
        .extracting(Diagnostic::element)
        .containsExactly("app.war!/WEB-INF/classes/com/acme/Calc.class");
  }

  @Test
  void recognizesAnEmptyZipByItsEndOfCentralDirectorySignature() throws IOException {
    Path empty = dir.resolve("empty.jar");
    try (OutputStream out = Files.newOutputStream(empty);
        ZipOutputStream zip = new ZipOutputStream(out)) {
      zip.finish(); // No entries: only the end-of-central-directory record is written.
    }

    assertThat(LeakVerifier.isArchive(empty)).isTrue();
    assertThat(verify(List.of(empty), null)).isEmpty();
  }

  @Test
  void deduplicatesRepeatedArtifactPaths() throws IOException {
    Path testJar = jar("main-tests.jar", Map.of("com/acme/Calc.class", openedCalc));

    List<Diagnostic> leaks = verify(List.of(testJar, testJar), null);

    assertThat(leaks).hasSize(1);
  }

  @Test
  void severityFollowsThePolicy() throws IOException {
    Path testJar = jar("main-tests.jar", Map.of("com/acme/Calc.class", openedCalc));
    Policy warn = Policy.builder().severity(RuleId.GB0601, Severity.WARN).build();

    assertThat(LeakVerifier.verify(List.of(classes), transformed, List.of(testJar), null, warn))
        .singleElement()
        .extracting(Diagnostic::severity)
        .isEqualTo(Severity.WARN);
  }

  /**
   * One magic number per container format {@code isOtherContainer} knows, and a name without a
   * hint.
   */
  static Stream<Arguments> otherContainers() {
    byte[] tar = new byte[512];
    System.arraycopy("ustar".getBytes(StandardCharsets.US_ASCII), 0, tar, 257, 5);
    return Stream.of(
        Arguments.of("bzip2", "BZh91AY".getBytes(StandardCharsets.US_ASCII)),
        Arguments.of("xz", new byte[] {(byte) 0xFD, '7', 'z', 'X', 'Z', 0, 0}),
        Arguments.of("zstd", new byte[] {0x28, (byte) 0xB5, 0x2F, (byte) 0xFD, 0}),
        Arguments.of("7z", new byte[] {'7', 'z', (byte) 0xBC, (byte) 0xAF, 0x27, 0x1C, 0}),
        Arguments.of("rpm", new byte[] {(byte) 0xED, (byte) 0xAB, (byte) 0xEE, (byte) 0xDB, 3}),
        Arguments.of("deb", "!<arch>\ndebian-binary".getBytes(StandardCharsets.US_ASCII)),
        Arguments.of("tar", tar));
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("otherContainers")
  void everyKnownContainerFormatIsReportedAsNotChecked(String format, byte[] content)
      throws IOException {
    Path container = dir.resolve("app." + format);
    Files.write(container, content);

    assertThat(verify(List.of(container), null))
        .singleElement()
        .extracting(Diagnostic::rule, Diagnostic::element)
        .containsExactly(RuleId.GB0603, "app." + format);
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("otherContainers")
  void aFileCutOffBeforeItsMagicNumberEndsIsNoContainer(String format, byte[] content)
      throws IOException {
    int length = format.equals("tar") ? 261 : 2;
    Path truncated = dir.resolve("cut." + format);
    Files.write(truncated, Arrays.copyOf(content, length));

    assertThat(verify(List.of(truncated), null)).isEmpty();
  }

  @Test
  void aFileWithoutAnyKnownSignatureIsNoContainer() throws IOException {
    Path text = dir.resolve("notes.bin");
    Files.writeString(text, "plain text, no signature");
    Path empty = Files.createFile(dir.resolve("empty.bin"));

    assertThat(verify(List.of(text, empty), null)).isEmpty();
  }

  @Test
  void aWarOrEarThatIsNoZipIsReportedAsNotChecked() throws IOException {
    Path war = dir.resolve("broken.war");
    Files.writeString(war, "not a zip");
    Path ear = dir.resolve("broken.ear");
    Files.writeString(ear, "not a zip either");

    assertThat(verify(List.of(war, ear), null))
        .extracting(Diagnostic::rule, Diagnostic::element)
        .containsExactly(
            Tuple.tuple(RuleId.GB0603, "broken.ear"), Tuple.tuple(RuleId.GB0603, "broken.war"));
  }

  @Test
  void aScriptWithAShebangThatIsNoZipIsReportedAsNotChecked() throws IOException {
    Path script = dir.resolve("launcher.sh");
    Files.writeString(script, "#!/bin/sh\necho start\n");

    assertThat(verify(List.of(script), null))
        .singleElement()
        .extracting(Diagnostic::rule, Diagnostic::element)
        .containsExactly(RuleId.GB0603, "launcher.sh");
  }

  @Test
  void theNotCheckedMessageOfAScriptSaysItIsAScriptNotAnArchive() throws IOException {
    Path script = dir.resolve("launcher.sh");
    Files.writeString(script, "#!/bin/sh\necho start\n");

    assertThat(verify(List.of(script), null))
        .singleElement()
        .extracting(Diagnostic::message)
        .asString()
        .contains("script")
        .doesNotContain("archive or compressed file");
  }

  @Test
  void aTopLevelJmodWithItsHeaderContainingAnOpenedClassIsDetected() throws IOException {
    Path jmod = jmod("mod.jmod", Map.of("classes/com/acme/Calc.class", openedCalc));

    assertThat(LeakVerifier.isArchive(jmod)).isFalse();

    assertThat(verify(List.of(jmod), null))
        .extracting(Diagnostic::rule, Diagnostic::element)
        .containsExactly(Tuple.tuple(RuleId.GB0601, "mod.jmod!/classes/com/acme/Calc.class"));
  }

  @Test
  void aTopLevelJmodThatIsNoZipAtAllIsReportedAsNotChecked() throws IOException {
    Path jmod = dir.resolve("broken.jmod");
    Files.write(jmod, new byte[] {'J', 'M', 1, 0, 'x', 'y'});

    assertThat(verify(List.of(jmod), null))
        .extracting(Diagnostic::rule, Diagnostic::element)
        .containsExactly(Tuple.tuple(RuleId.GB0603, "broken.jmod"));
  }

  @Test
  void aTopLevelRarThatIsNoZipAtAllIsReportedAsNotChecked() throws IOException {
    Path rar = dir.resolve("broken.rar");
    Files.writeString(rar, "not a zip");

    assertThat(verify(List.of(rar), null))
        .extracting(Diagnostic::rule, Diagnostic::element)
        .containsExactly(Tuple.tuple(RuleId.GB0603, "broken.rar"));
  }

  @Test
  void nestedRarAndJmodArchivesAreDescendedInto() throws IOException {
    Path rar = jar("a.rar", Map.of("com/acme/Calc.class", openedCalc));
    Path jmod = jmod("b.jmod", Map.of("classes/com/acme/Calc.class", openedCalc));
    Path outer =
        jar(
            "outer.jar",
            Map.of(
                "lib/a.rar",
                Files.readAllBytes(rar),
                "lib/b.jmod",
                Files.readAllBytes(jmod),
                "lib/c.rar",
                "not a zip".getBytes(StandardCharsets.UTF_8)));

    assertThat(verify(List.of(outer), null))
        .extracting(Diagnostic::rule, Diagnostic::element)
        .containsExactlyInAnyOrder(
            Tuple.tuple(RuleId.GB0601, "outer.jar!/lib/a.rar!/com/acme/Calc.class"),
            Tuple.tuple(RuleId.GB0601, "outer.jar!/lib/b.jmod!/classes/com/acme/Calc.class"),
            Tuple.tuple(RuleId.GB0603, "outer.jar!/lib/c.rar"));
  }

  /** A jmod: the zip data behind the four-byte header {@code JM 1 0}. */
  private Path jmod(String name, Map<String, byte[]> entries) throws IOException {
    byte[] zip = Files.readAllBytes(jar(name + ".zip", entries));
    byte[] bytes = new byte[4 + zip.length];
    bytes[0] = 'J';
    bytes[1] = 'M';
    bytes[2] = 1;
    System.arraycopy(zip, 0, bytes, 4, zip.length);
    Path jmod = dir.resolve(name);
    Files.write(jmod, bytes);
    return jmod;
  }

  @Test
  void aFileThatOnlyStartsWithAHashOrIsOneByteLongIsNoExecutableArchive() throws IOException {
    Path comment = dir.resolve("comment.txt");
    Files.writeString(comment, "# not a shebang");
    Path single = dir.resolve("single.txt");
    Files.writeString(single, "#");

    assertThat(verify(List.of(comment, single), null)).isEmpty();
  }

  @Test
  void aFileThatStartsLikeAZipButIsTooShortOrHasAnotherSignatureIsNoArchive() throws IOException {
    Path shortFile = dir.resolve("short.dat");
    Files.write(shortFile, new byte[] {'P', 'K'});
    Path otherSignature = dir.resolve("other.dat");
    Files.write(otherSignature, new byte[] {'P', 'K', 7, 8});
    Path notPk = dir.resolve("notpk.dat");
    Files.write(notPk, new byte[] {'P', 'X', 3, 4});

    assertThat(LeakVerifier.isArchive(shortFile)).isFalse();
    assertThat(LeakVerifier.isArchive(otherSignature)).isFalse();
    assertThat(LeakVerifier.isArchive(notPk)).isFalse();
    assertThat(LeakVerifier.isArchive(dir)).isFalse();
  }

  @Test
  void aClassOnlyTheOpenedDirectoryHasIsNoOpenedCopyOfAnOriginal() throws IOException {
    Path extra = Files.createDirectories(transformed.resolve("com/acme")).resolve("Extra.class");
    Files.write(extra, plain);
    Path artifact = jar("extra.jar", Map.of("com/acme/Extra.class", plain));

    assertThat(verify(List.of(artifact), null)).isEmpty();
  }

  @Test
  void aChangedCopyThatWidensNothingIsNoLeakInAnArtifactThatIsNotTheMainOne() throws IOException {
    Path repackaged =
        jar("repackaged.jar", Map.of("com/acme/Calc.class", withSourceAttribute(originalCalc)));

    assertThat(verify(List.of(repackaged), null)).isEmpty();
  }

  @Test
  void packagingToolsMayRewriteAModuleDescriptorBelowAPackageToo() throws IOException {
    Path module = Files.createDirectories(classes.resolve("sub")).resolve("module-info.class");
    Files.write(module, new byte[] {1, 2, 3});
    Path main = jar("main.jar", Map.of("sub/module-info.class", new byte[] {1, 2, 3, 4}));

    assertThat(verify(List.of(main), main)).isEmpty();
  }

  @Test
  void filesThatAreNoClassesInTheCompilerOutputAreNotCompared() throws IOException {
    Files.writeString(classes.resolve("notes.txt"), "resource");
    Path main = jar("main.jar", Map.of("notes.txt", "changed".getBytes(StandardCharsets.UTF_8)));

    assertThat(verify(List.of(main), main)).isEmpty();
  }

  @Test
  void exactCopiesOnlyFindsTheOpenedClassAtAnyPathAndDepth() throws IOException {
    Path inner = jar("inner.jar", Map.of("com/acme/Calc.class", openedCalc));
    Path outer =
        jar(
            "outer.jar",
            Map.of(
                "BOOT-INF/lib/inner.jar",
                Files.readAllBytes(inner),
                "other/Calc.class",
                openedCalc));

    assertThat(verifyExactCopies(List.of(outer)))
        .extracting(Diagnostic::element)
        .containsExactly(
            "outer.jar!/BOOT-INF/lib/inner.jar!/com/acme/Calc.class",
            "outer.jar!/other/Calc.class");
  }

  @Test
  void exactCopiesOnlyIgnoresACopyWiderThanTheCompilerOutputThatIsNoOpenedClass()
      throws IOException {
    // An older, wider build of a class that has been narrowed since: not the opened class itself.
    Path stale =
        jar(
            "stale.jar",
            Map.of("com/acme/Calc.class", stripMarker(withSourceAttribute(openedCalc))));

    assertThat(verify(List.of(stale), null)).hasSize(1);
    assertThat(verifyExactCopies(List.of(stale))).isEmpty();
  }

  @Test
  void exactCopiesOnlyIgnoresARelocatedWiderCopyWithoutTheMarker() throws IOException {
    Path shaded =
        jar(
            "shaded.jar",
            Map.of(
                "shaded/com/acme/Calc.class",
                stripMarker(relocate(openedCalc, "shaded/com/acme/Calc"))));

    assertThat(verify(List.of(shaded), null)).hasSize(1);
    assertThat(verifyExactCopies(List.of(shaded))).isEmpty();
  }

  @Test
  void exactCopiesOnlyDoesNotRequireTheCompilerOutputUnchanged() throws IOException {
    Path changed =
        jar("changed.jar", Map.of("com/acme/Calc.class", withSourceAttribute(originalCalc)));

    assertThat(verifyExactCopies(List.of(changed))).isEmpty();
  }

  private static final Map<String, String> RELOCATABLE =
      Map.of(
          "org/dep/Dep.java",
          "package org.dep; public class Dep {}",
          "com/acme/Svc.java",
          """
          package com.acme;
          import org.dep.Dep;
          public class Svc { Dep field; void apply(Dep dep) {} void plain() {} }
          """);

  @Test
  void anOpenedMemberWhoseDescriptorNamesARelocatedTypeIsReportedInTheMainArtifact()
      throws IOException {
    Path svcClasses = Fixtures.compile(dir.resolve("svc"), 17, RELOCATABLE);
    byte[] svc = Files.readAllBytes(svcClasses.resolve("com/acme/Svc.class"));
    Path opened = openedDir("svc-opened", rewrite(svc, new WidenMember("apply")));
    Path main =
        jar(
            "main.jar",
            Map.of("com/acme/Svc.class", relocateType(rewrite(svc, new WidenMember("apply")))));

    assertThat(
            LeakVerifier.verify(
                List.of(svcClasses), List.of(opened), List.of(main), main, Policy.defaults()))
        .singleElement()
        .extracting(Diagnostic::message)
        .asString()
        .contains("access flags wider than the compiler output");
  }

  @Test
  void aWidenedMemberWhoseDescriptorNamesARelocatedTypeIsReportedInTheMainArtifact()
      throws IOException {
    Path svcClasses = Fixtures.compile(dir.resolve("svc"), 17, RELOCATABLE);
    byte[] svc = Files.readAllBytes(svcClasses.resolve("com/acme/Svc.class"));
    Path main =
        jar(
            "main.jar",
            Map.of("com/acme/Svc.class", relocateType(rewrite(svc, new WidenMember("apply")))));

    assertThat(
            LeakVerifier.verify(
                List.of(svcClasses), List.of(transformed), List.of(main), main, Policy.defaults()))
        .singleElement()
        .extracting(Diagnostic::message)
        .asString()
        .startsWith(LeakVerifier.MAIN_ARTIFACT_WIDENED);
  }

  @Test
  void anOpenedMemberWhoseDescriptorNamesARelocatedTypeIsReportedInAnotherArchive()
      throws IOException {
    Path svcClasses = Fixtures.compile(dir.resolve("svc"), 17, RELOCATABLE);
    byte[] svc = Files.readAllBytes(svcClasses.resolve("com/acme/Svc.class"));
    Path opened = openedDir("svc-opened", rewrite(svc, new WidenMember("apply")));
    Path shaded =
        jar(
            "shaded.jar",
            Map.of("com/acme/Svc.class", relocateType(rewrite(svc, new WidenMember("apply")))));

    assertThat(
            LeakVerifier.verify(
                List.of(svcClasses), List.of(opened), List.of(shaded), null, Policy.defaults()))
        .singleElement()
        .extracting(Diagnostic::message)
        .asString()
        .contains("access flags wider than the compiler output");
  }

  @Test
  void aWidenedFieldOfARelocatedTypeIsReportedInTheMainArtifact() throws IOException {
    Path svcClasses = Fixtures.compile(dir.resolve("svc"), 17, RELOCATABLE);
    byte[] svc = Files.readAllBytes(svcClasses.resolve("com/acme/Svc.class"));
    Path main =
        jar(
            "main.jar",
            Map.of("com/acme/Svc.class", relocateType(rewrite(svc, new WidenMember("field")))));

    assertThat(
            LeakVerifier.verify(
                List.of(svcClasses), List.of(transformed), List.of(main), main, Policy.defaults()))
        .singleElement()
        .extracting(Diagnostic::message)
        .asString()
        .startsWith(LeakVerifier.MAIN_ARTIFACT_WIDENED);
  }

  @Test
  void aRelocatedTypeInADescriptorWithoutWideningIsAcceptedInTheMainArtifact() throws IOException {
    Path svcClasses = Fixtures.compile(dir.resolve("svc"), 17, RELOCATABLE);
    byte[] svc = Files.readAllBytes(svcClasses.resolve("com/acme/Svc.class"));
    Path main = jar("main.jar", Map.of("com/acme/Svc.class", relocateType(svc)));

    assertThat(
            LeakVerifier.verify(
                List.of(svcClasses), List.of(transformed), List.of(main), main, Policy.defaults()))
        .isEmpty();
  }

  @Test
  void aDependencyClassThatLooksLikeAnOriginalIsNoRelocatedCopyWhileTheOriginalIsInTheArchive()
      throws IOException {
    Path lib =
        Fixtures.compile(
            dir.resolve("lib"),
            17,
            Map.of(
                "org/lib/ParseException.java",
                "package org.lib; public class ParseException extends RuntimeException {"
                    + " public ParseException(String m) { super(m); } }"));
    Path app =
        Fixtures.compile(
            dir.resolve("app"),
            17,
            Map.of(
                "com/acme/ParseException.java",
                "package com.acme; class ParseException extends RuntimeException {"
                    + " ParseException(String m) { super(m); } }"));
    byte[] original = Files.readAllBytes(app.resolve("com/acme/ParseException.class"));
    byte[] dependency = Files.readAllBytes(lib.resolve("org/lib/ParseException.class"));
    Path uber =
        jar(
            "uber.jar",
            Map.of(
                "com/acme/ParseException.class",
                original,
                "org/lib/ParseException.class",
                dependency));
    Path relocatedOnly = jar("relocated.jar", Map.of("org/lib/ParseException.class", dependency));

    assertThat(
            LeakVerifier.verify(
                List.of(app), List.of(transformed), List.of(uber), uber, Policy.defaults()))
        .isEmpty();
    assertThat(
            LeakVerifier.verify(
                List.of(app),
                List.of(transformed),
                List.of(relocatedOnly),
                relocatedOnly,
                Policy.defaults()))
        .singleElement()
        .extracting(Diagnostic::message)
        .asString()
        .startsWith(LeakVerifier.MAIN_ARTIFACT_WIDENED);
  }

  @Test
  void aDependencyClassThatLooksLikeAnOpenedClassIsNoRelocatedCopyWhileTheOriginalIsInTheArchive()
      throws IOException {
    Path app =
        Fixtures.compile(
            dir.resolve("app"),
            17,
            Map.of("com/acme/Svc.java", "package com.acme; public class Svc { void apply() {} }"));
    Path lib =
        Fixtures.compile(
            dir.resolve("lib"),
            17,
            Map.of(
                "org/lib/Svc.java",
                "package org.lib; public class Svc { public void apply() {} }"));
    byte[] original = Files.readAllBytes(app.resolve("com/acme/Svc.class"));
    byte[] dependency = Files.readAllBytes(lib.resolve("org/lib/Svc.class"));
    Path opened = openedDir("svc-opened", rewrite(original, new WidenMember("apply")));
    Path uber =
        jar("uber.jar", Map.of("com/acme/Svc.class", original, "org/lib/Svc.class", dependency));
    Path relocatedOnly = jar("relocated.jar", Map.of("org/lib/Svc.class", dependency));

    assertThat(
            LeakVerifier.verify(
                List.of(app), List.of(opened), List.of(uber), null, Policy.defaults()))
        .isEmpty();
    assertThat(
            LeakVerifier.verify(
                List.of(app), List.of(opened), List.of(relocatedOnly), null, Policy.defaults()))
        .singleElement()
        .extracting(Diagnostic::message)
        .asString()
        .contains("access flags wider than the compiler output");
  }

  @Test
  void aRelocatedOpenedCopyNextToTheIntactOriginalIsReportedNamingBoth() throws IOException {
    Path uber =
        jar(
            "uber.jar",
            Map.of(
                "com/acme/Calc.class",
                originalCalc,
                "shaded/com/acme/Calc.class",
                relocate(openedCalc, "shaded/com/acme/Calc")));

    assertThat(verify(List.of(uber), null))
        .singleElement()
        .satisfies(leak -> {
          assertThat(leak.rule()).isEqualTo(RuleId.GB0601);
          assertThat(leak.element()).isEqualTo("uber.jar!/shaded/com/acme/Calc.class");
          assertThat(leak.message())
              .contains("shaded/com/acme/Calc.class")
              .contains("is an opened copy of com/acme/Calc.class");
        });
  }

  @Test
  void anOpenedCopyThatAToolChangedBeyondRecognitionIsFoundByItsMarker() throws IOException {
    byte[] instrumented = addField(openedCalc);
    Path boot =
        jar(
            "app.jar",
            Map.of(
                "BOOT-INF/classes/com/acme/Calc.class",
                originalCalc,
                "BOOT-INF/lib/instrumented.jar",
                Files.readAllBytes(
                    jar("instrumented.jar", Map.of("com/acme/Calc.class", instrumented)))));

    assertThat(verify(List.of(boot), null))
        .singleElement()
        .satisfies(leak -> {
          assertThat(leak.rule()).isEqualTo(RuleId.GB0601);
          assertThat(leak.element())
              .isEqualTo("app.jar!/BOOT-INF/lib/instrumented.jar!/com/acme/Calc.class");
          assertThat(leak.message()).contains("is an opened copy of com/acme/Calc.class");
        });
  }

  @Test
  void aMarkedCopyWhoseOriginalIsNotInTheArchiveIsReportedWithoutNamingAnOriginal()
      throws IOException {
    Path jar = jar("lone.jar", Map.of("com/acme/Calc.class", addField(openedCalc)));

    assertThat(verify(List.of(jar), null))
        .singleElement()
        .extracting(Diagnostic::message)
        .asString()
        .contains("com/acme/Calc.class")
        .contains("GlassBoxOpened")
        .doesNotContain("is an opened copy of");
  }

  @Test
  void aMarkedCopyIsAlsoFoundWhenOnlyExactCopiesAreChecked() throws IOException {
    Path stale = jar("stale.jar", Map.of("com/acme/Calc.class", addField(openedCalc)));

    assertThat(verifyExactCopies(List.of(stale))).hasSize(1);
  }

  @Test
  void aDependencyClassWithTheShapeOfAProjectClassIsNoCopyInASpringBootLayout() throws IOException {
    byte[] dependency = relocate(stripMarker(openedCalc), "dep/Calc");
    Path dependencyJar = jar("dep.jar", Map.of("dep/Calc.class", dependency));
    Path boot =
        jar(
            "app.jar",
            Map.of(
                "BOOT-INF/classes/com/acme/Calc.class",
                originalCalc,
                "BOOT-INF/lib/dep.jar",
                Files.readAllBytes(dependencyJar)));

    assertThat(verify(List.of(boot), null)).isEmpty();
  }

  @Test
  void aDependencyClassWithTheShapeOfAProjectClassIsNoCopyInAWarLayout() throws IOException {
    byte[] dependency = relocate(stripMarker(openedCalc), "dep/Calc");
    Path dependencyJar = jar("dep.jar", Map.of("dep/Calc.class", dependency));
    Path war =
        jar(
            "app.war",
            Map.of(
                "WEB-INF/classes/com/acme/Calc.class",
                originalCalc,
                "WEB-INF/lib/dep.jar",
                Files.readAllBytes(dependencyJar)));

    assertThat(verify(List.of(war), null)).isEmpty();
  }

  @Test
  void aDependencyClassWithTheSameNameAndMembersButOtherCodeIsNoRelocatedCopy() throws IOException {
    // The same simple name and members as the opened Calc, wider, but its own code: a class of a
    // library that happens to look alike, next to the application jar in a distribution zip.
    Path library =
        Fixtures.compile(
            dir.resolve("library"),
            17,
            Map.of(
                "org/lib/Calc.java",
                "package org.lib; public class Calc { public int discount(int p) { return p * 2; } }"));
    Path libraryJar =
        jar(
            "lib.jar",
            Map.of(
                "org/lib/Calc.class", Files.readAllBytes(library.resolve("org/lib/Calc.class"))));
    Path distribution = jar("app.zip", Map.of("lib/lib.jar", Files.readAllBytes(libraryJar)));

    assertThat(verify(List.of(distribution), null)).isEmpty();
  }

  @Test
  void aRelocatedCopyIsComparedWithEveryOriginalOfItsShape() throws IOException {
    // Two project classes alike in name, members and code; only one of them is private. A relocated
    // copy of the public one is that one's copy, not a widened copy of the private one.
    Path twins =
        Fixtures.compile(
            dir.resolve("twins"),
            17,
            Map.of(
                "com/acme/a/Util.java",
                "package com.acme.a; public class Util { private int one() { return 1; } }",
                "com/acme/b/Util.java",
                "package com.acme.b; public class Util { public int one() { return 1; } }"));
    Path twinsOpened = dir.resolve("twins-opened");
    GlassBoxTransformer.transform(twins, twinsOpened, Options.defaults());
    byte[] publicTwin = Files.readAllBytes(twins.resolve("com/acme/b/Util.class"));
    Path shaded = jar("shaded.jar", Map.of("x/Util.class", relocate(publicTwin, "x/Util")));

    assertThat(
            LeakVerifier.verify(
                List.of(twins), twinsOpened, List.of(shaded), null, Policy.defaults()))
        .isEmpty();
  }

  @Test
  void aMarkerlessRelocatedCopyIsStillFoundByItsShapeWhenTheOriginalIsNotInTheArchive()
      throws IOException {
    byte[] relocated = stripMarker(relocate(openedCalc, "shaded/com/acme/Calc"));
    Path shaded = jar("shaded.jar", Map.of("shaded/com/acme/Calc.class", relocated));

    assertThat(verify(List.of(shaded), null))
        .singleElement()
        .extracting(Diagnostic::message)
        .asString()
        .contains("access flags wider than the compiler output");
  }

  @Test
  void aShrunkClassThatKeptTheOtherOverloadIsNotWiderThanTheCompilerOutput() throws IOException {
    Path app =
        Fixtures.compile(
            dir.resolve("overloads"),
            17,
            Map.of(
                "com/acme/Over.java",
                """
                package com.acme;
                public class Over {
                  private void m(java.util.List<String> list) {}
                  public void m(java.awt.List list) {}
                }
                """));
    byte[] original = Files.readAllBytes(app.resolve("com/acme/Over.class"));
    Path main =
        jar(
            "main.jar",
            Map.of("com/acme/Over.class", dropMethod(original, "m(Ljava/util/List;)V")));

    assertThat(
            LeakVerifier.verify(
                List.of(app), List.of(transformed), List.of(main), main, Policy.defaults()))
        .isEmpty();
  }

  private Path openedDir(String name, byte[] svc) throws IOException {
    Path opened = Files.createDirectories(dir.resolve(name).resolve("com/acme"));
    Files.write(opened.resolve("Svc.class"), svc);
    return dir.resolve(name);
  }

  /** Relocates {@code org.dep.Dep} to {@code shaded.Dep} in the member descriptors. */
  private static byte[] relocateType(byte[] bytes) {
    ClassReader reader = new ClassReader(bytes);
    ClassWriter writer = new ClassWriter(0);
    reader.accept(
        new ClassVisitor(Opcodes.ASM9, writer) {
          @Override
          public FieldVisitor visitField(
              int access, String name, String descriptor, String signature, Object value) {
            return super.visitField(
                access, name, descriptor.replace("Lorg/dep/Dep;", "Lshaded/Dep;"), null, value);
          }

          @Override
          public MethodVisitor visitMethod(
              int access, String name, String descriptor, String signature, String[] exceptions) {
            return super.visitMethod(
                access,
                name,
                descriptor.replace("Lorg/dep/Dep;", "Lshaded/Dep;"),
                null,
                exceptions);
          }
        },
        0);
    return writer.toByteArray();
  }

  /** Makes the field or method with the given name public. */
  private static final class WidenMember implements Edit {
    private final String member;

    WidenMember(String member) {
      this.member = member;
    }

    @Override
    public ClassVisitor visitor(ClassVisitor next) {
      return new ClassVisitor(Opcodes.ASM9, next) {
        @Override
        public FieldVisitor visitField(
            int access, String name, String descriptor, String signature, Object value) {
          int widened = name.equals(member) ? access | Opcodes.ACC_PUBLIC : access;
          return super.visitField(widened, name, descriptor, signature, value);
        }

        @Override
        public MethodVisitor visitMethod(
            int access, String name, String descriptor, String signature, String[] exceptions) {
          int widened = name.equals(member) ? access | Opcodes.ACC_PUBLIC : access;
          return super.visitMethod(widened, name, descriptor, signature, exceptions);
        }
      };
    }
  }

  private List<Diagnostic> verifyExactCopies(List<Path> artifacts) {
    return LeakVerifier.verifyExactCopies(
        List.of(classes), List.of(transformed), artifacts, Policy.defaults());
  }

  private List<Diagnostic> verify(List<Path> artifacts, Path main) {
    return LeakVerifier.verify(List.of(classes), transformed, artifacts, main, Policy.defaults());
  }

  /**
   * A single-entry archive whose central directory opens fine but whose entry fails to read: a
   * valid archive with one byte of its compressed data flipped after writing, so the local header,
   * the central directory and its recorded CRC all still agree with each other, just not with the
   * (now corrupted) bytes {@link java.util.zip.ZipFile}'s input stream reads back.
   */
  private Path corruptJar(String name, String entryName, byte[] data) throws IOException {
    Path jar = jar(name, Map.of(entryName, data));
    byte[] bytes = Files.readAllBytes(jar);
    // The local file header of this (only) entry starts at offset 0: signature(4) version(2)
    // flags(2) method(2) time(2) date(2) crc(4) compressedSize(4) uncompressedSize(4) nameLen(2)
    // extraLen(2), then the name, the extra field and the compressed data.
    int nameLen = (bytes[26] & 0xFF) | ((bytes[27] & 0xFF) << 8);
    int extraLen = (bytes[28] & 0xFF) | ((bytes[29] & 0xFF) << 8);
    int dataStart = 30 + nameLen + extraLen;
    bytes[dataStart] ^= (byte) 0xFF;
    Files.write(jar, bytes);
    return jar;
  }

  private Path jar(String name, Map<String, byte[]> entries) throws IOException {
    Path jar = dir.resolve(name);
    try (OutputStream out = Files.newOutputStream(jar);
        ZipOutputStream zip = new ZipOutputStream(out)) {
      for (Map.Entry<String, byte[]> entry : entries.entrySet()) {
        zip.putNextEntry(new ZipEntry(entry.getKey()));
        zip.write(entry.getValue());
        zip.closeEntry();
      }
    }
    return jar;
  }

  /** Removes the opened-class marker, as a tool that drops invisible annotations would. */
  private static byte[] stripMarker(byte[] bytes) {
    ClassReader reader = new ClassReader(bytes);
    ClassWriter writer = new ClassWriter(0);
    reader.accept(
        new ClassVisitor(Opcodes.ASM9, writer) {
          @Override
          public org.objectweb.asm.AnnotationVisitor visitAnnotation(
              String descriptor, boolean visible) {
            return descriptor.endsWith("/GlassBoxOpened;")
                ? null
                : super.visitAnnotation(descriptor, visible);
          }
        },
        0);
    return writer.toByteArray();
  }

  /** Removes line numbers, the source file and local variable names, as a shrinker does. */
  private static byte[] stripDebug(byte[] bytes) {
    ClassReader reader = new ClassReader(bytes);
    ClassWriter writer = new ClassWriter(0);
    reader.accept(writer, ClassReader.SKIP_DEBUG);
    return writer.toByteArray();
  }

  /** Adds a field, as a coverage or other instrumenting tool does. */
  private static byte[] addField(byte[] bytes) {
    ClassReader reader = new ClassReader(bytes);
    ClassWriter writer = new ClassWriter(0);
    reader.accept(
        new ClassVisitor(Opcodes.ASM9, writer) {
          @Override
          public void visitEnd() {
            super.visitField(Opcodes.ACC_PRIVATE | Opcodes.ACC_SYNTHETIC, "$extra", "I", null, null)
                .visitEnd();
            super.visitEnd();
          }
        },
        0);
    return writer.toByteArray();
  }

  /** Removes the method with this name and descriptor, as a shrinker does. */
  private static byte[] dropMethod(byte[] bytes, String nameAndDescriptor) {
    ClassReader reader = new ClassReader(bytes);
    ClassWriter writer = new ClassWriter(0);
    reader.accept(
        new ClassVisitor(Opcodes.ASM9, writer) {
          @Override
          public MethodVisitor visitMethod(
              int access, String name, String descriptor, String signature, String[] exceptions) {
            return (name + descriptor).equals(nameAndDescriptor)
                ? null
                : super.visitMethod(access, name, descriptor, signature, exceptions);
          }
        },
        0);
    return writer.toByteArray();
  }

  /** Rewrites the class name, as a relocating shade plugin would, leaving members untouched. */
  private static byte[] relocate(byte[] bytes, String newInternalName) {
    ClassReader reader = new ClassReader(bytes);
    ClassWriter writer = new ClassWriter(0);
    reader.accept(
        new ClassVisitor(Opcodes.ASM9, writer) {
          @Override
          public void visit(
              int version,
              int access,
              String name,
              String signature,
              String superName,
              String[] interfaces) {
            super.visit(version, access, newInternalName, signature, superName, interfaces);
          }
        },
        0);
    return writer.toByteArray();
  }

  private static byte[] rewrite(byte[] bytes, Edit edit) {
    ClassReader reader = new ClassReader(bytes);
    ClassWriter writer = new ClassWriter(0);
    reader.accept(edit.visitor(writer), 0);
    return writer.toByteArray();
  }

  private interface Edit {
    ClassVisitor visitor(ClassVisitor next);
  }

  /** Makes the package-private method {@code run} public. */
  private static final class Widen implements Edit {
    @Override
    public ClassVisitor visitor(ClassVisitor next) {
      return new ClassVisitor(Opcodes.ASM9, next) {
        @Override
        public MethodVisitor visitMethod(
            int access, String name, String descriptor, String signature, String[] exceptions) {
          int widened = name.equals("run") ? access | Opcodes.ACC_PUBLIC : access;
          return super.visitMethod(widened, name, descriptor, signature, exceptions);
        }
      };
    }
  }

  /** Removes {@code final} from the class. */
  private static final class DropFinal implements Edit {
    @Override
    public ClassVisitor visitor(ClassVisitor next) {
      return new ClassVisitor(Opcodes.ASM9, next) {
        @Override
        public void visit(
            int version,
            int access,
            String name,
            String signature,
            String superName,
            String[] interfaces) {
          super.visit(version, access & ~Opcodes.ACC_FINAL, name, signature, superName, interfaces);
        }
      };
    }
  }

  /** Drops the {@code PermittedSubclasses} attribute. */
  private static final class Unseal implements Edit {
    @Override
    public ClassVisitor visitor(ClassVisitor next) {
      return new ClassVisitor(Opcodes.ASM9, next) {
        @Override
        public void visitPermittedSubclass(String permittedSubclass) {}
      };
    }
  }

  private static byte[] withSourceAttribute(byte[] bytes) {
    ClassReader reader = new ClassReader(bytes);
    ClassWriter writer = new ClassWriter(0);
    reader.accept(
        new ClassVisitor(Opcodes.ASM9, writer) {
          @Override
          public void visitSource(String source, String debug) {
            super.visitSource("Repackaged.java", debug);
          }
        },
        0);
    return writer.toByteArray();
  }
}
