/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.core;

import static com.macstab.glassbox.core.Bytecode.isPublic;
import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.macstab.glassbox.rules.Declaration;
import com.macstab.glassbox.rules.RuleId;

/** A {@code META-INF/versions/<N>/} copy of an opened class must be opened with the same plan. */
class MultiReleaseTest {

  private static final Map<String, String> SOURCE =
      Map.of(
          "com/acme/Calc.java",
          """
          package com.acme;
          import com.macstab.glassbox.GlassBox;
          public class Calc {
            @GlassBox("exercised by the test") private int secret() { return 42; }
          }
          """);

  // The override release must be valid for the javac running the test, which varies across the
  // JDK test matrix (testJdk17, testJdk21, ...); the base release only needs to be older than it.
  private static final int BASE_RELEASE = 11;
  private static final int OVERRIDE_RELEASE = Runtime.version().feature();

  @Test
  void opensTheVersionedCopyOfTheMainOutput(@TempDir Path dir) throws IOException {
    Path base = Fixtures.compile(dir.resolve("base"), BASE_RELEASE, SOURCE);
    Path override = Fixtures.compile(dir.resolve("override"), OVERRIDE_RELEASE, SOURCE);
    Path merged = Files.createDirectories(dir.resolve("merged"));
    Files.createDirectories(merged.resolve("com/acme"));
    Files.copy(base.resolve("com/acme/Calc.class"), merged.resolve("com/acme/Calc.class"));
    Path versioned =
        Files.createDirectories(
            merged.resolve("META-INF/versions/" + OVERRIDE_RELEASE + "/com/acme"));
    Files.copy(override.resolve("com/acme/Calc.class"), versioned.resolve("Calc.class"));
    Path out = dir.resolve("out");

    Report report = GlassBoxTransformer.transform(merged, out, Options.defaults());

    assertThat(report.hasErrors()).as(report.toJson()).isFalse();
    assertThat(isPublic(Bytecode.of(out, "com/acme/Calc").methodAccess("secret", "()I"))).isTrue();
    assertThat(
            isPublic(
                Bytecode.of(out, "META-INF/versions/" + OVERRIDE_RELEASE + "/com/acme/Calc")
                    .methodAccess("secret", "()I")))
        .isTrue();
  }

  @Test
  void opensTheVersionedCopyOfALibraryJarAndRecordsItForLeakVerification(@TempDir Path dir)
      throws IOException {
    Map<String, String> library =
        Map.of(
            "com/acme/sdk/Client.java",
            """
            package com.acme.sdk;
            public class Client {
              private int retries;
            }
            """);
    Path base = Fixtures.compile(dir.resolve("base"), BASE_RELEASE, library);
    Path override = Fixtures.compile(dir.resolve("override"), OVERRIDE_RELEASE, library);
    Path jar = multiReleaseJar(dir.resolve("sdk.jar"), base, override);
    String versionedPath = "META-INF/versions/" + OVERRIDE_RELEASE + "/com/acme/sdk/Client";

    LibraryReport report =
        LibraryTransformer.transform(
            List.of(
                new Declaration(
                    "com.acme.ClientTest",
                    "com.acme.sdk.Client",
                    Map.of("reason", "exercised by the test", "fields", List.of("retries")),
                    "com/acme/ClientTest.java",
                    3)),
            List.of(jar),
            List.of(),
            dir.resolve("out"),
            Options.defaults());

    assertThat(report.hasErrors()).as(report.diagnostics().toString()).isFalse();
    assertThat(
            isPublic(Bytecode.of(dir.resolve("out/opened"), versionedPath).fieldAccess("retries")))
        .isTrue();
    assertThat(Files.exists(dir.resolve("out/original/" + versionedPath + ".class"))).isTrue();
  }

  @Test
  void rejectsATooNewVersionedClassFileOfTheMainOutputBeforeWritingAnything(@TempDir Path dir)
      throws IOException {
    Path base = Fixtures.compile(dir.resolve("base"), BASE_RELEASE, SOURCE);
    Path override = Fixtures.compile(dir.resolve("override"), OVERRIDE_RELEASE, SOURCE);
    Path merged = Files.createDirectories(dir.resolve("merged"));
    Files.createDirectories(merged.resolve("com/acme"));
    Files.copy(base.resolve("com/acme/Calc.class"), merged.resolve("com/acme/Calc.class"));
    Path versioned =
        Files.createDirectories(
            merged.resolve("META-INF/versions/" + OVERRIDE_RELEASE + "/com/acme"));
    Files.write(
        versioned.resolve("Calc.class"),
        tooNew(Files.readAllBytes(override.resolve("com/acme/Calc.class"))));
    Path out = dir.resolve("out");

    Report report = GlassBoxTransformer.transform(merged, out, Options.defaults());

    String path = "META-INF/versions/" + OVERRIDE_RELEASE + "/com/acme/Calc.class";
    assertThat(report.diagnostics())
        .singleElement()
        .satisfies(d -> {
          assertThat(d.rule()).isEqualTo(RuleId.GB0303);
          assertThat(d.element()).isEqualTo(path);
        });
    assertThat(files(out)).isEmpty();
  }

  @Test
  void rejectsATooNewVersionedClassFileOfALibraryJarBeforeWritingAnything(@TempDir Path dir)
      throws IOException {
    Map<String, String> library =
        Map.of(
            "com/acme/sdk/Client.java",
            """
            package com.acme.sdk;
            public class Client {
              private int retries;
            }
            """);
    Path base = Fixtures.compile(dir.resolve("base"), BASE_RELEASE, library);
    Path override = Fixtures.compile(dir.resolve("override"), OVERRIDE_RELEASE, library);
    Path tooNew = Files.createDirectories(dir.resolve("too-new/com/acme/sdk"));
    Files.write(
        tooNew.resolve("Client.class"),
        tooNew(Files.readAllBytes(override.resolve("com/acme/sdk/Client.class"))));
    Path jar = multiReleaseJar(dir.resolve("sdk.jar"), base, dir.resolve("too-new"));

    LibraryReport report =
        LibraryTransformer.transform(
            List.of(
                new Declaration(
                    "com.acme.ClientTest",
                    "com.acme.sdk.Client",
                    Map.of("reason", "exercised by the test", "fields", List.of("retries")),
                    "com/acme/ClientTest.java",
                    3)),
            List.of(jar),
            List.of(),
            dir.resolve("out"),
            Options.defaults());

    assertThat(report.diagnostics())
        .singleElement()
        .satisfies(d -> {
          assertThat(d.rule()).isEqualTo(RuleId.GB0303);
          assertThat(d.element())
              .isEqualTo(
                  "sdk.jar!/META-INF/versions/" + OVERRIDE_RELEASE + "/com/acme/sdk/Client.class");
        });
    assertThat(files(dir.resolve("out"))).isEmpty();
  }

  @Test
  void aTooNewBaseClassOfALibraryJarIsReportedOnceAndItsDeclarationDoesNotCrash(@TempDir Path dir)
      throws IOException {
    Map<String, String> library =
        Map.of(
            "com/acme/sdk/Client.java",
            """
            package com.acme.sdk;
            public class Client {
              private int retries;
            }
            """);
    Path base = Fixtures.compile(dir.resolve("base"), BASE_RELEASE, library);
    Path override = Fixtures.compile(dir.resolve("override"), OVERRIDE_RELEASE, library);
    Path tooNew = Files.createDirectories(dir.resolve("too-new/com/acme/sdk"));
    Files.write(
        tooNew.resolve("Client.class"),
        tooNew(Files.readAllBytes(base.resolve("com/acme/sdk/Client.class"))));
    Path jar = multiReleaseJar(dir.resolve("sdk.jar"), dir.resolve("too-new"), override);

    LibraryReport report =
        LibraryTransformer.transform(
            List.of(
                new Declaration(
                    "com.acme.ClientTest",
                    "com.acme.sdk.Client",
                    Map.of("reason", "exercised by the test", "fields", List.of("retries")),
                    "com/acme/ClientTest.java",
                    3)),
            List.of(jar),
            List.of(),
            dir.resolve("out"),
            Options.defaults());

    assertThat(report.diagnostics())
        .singleElement()
        .satisfies(d -> {
          assertThat(d.rule()).isEqualTo(RuleId.GB0303);
          assertThat(d.element()).isEqualTo("sdk.jar!/com/acme/sdk/Client.class");
        });
    assertThat(files(dir.resolve("out"))).isEmpty();
  }

  /** The same class file, claiming a class-file version no GlassBox release supports yet. */
  private static byte[] tooNew(byte[] classFile) {
    byte[] copy = classFile.clone();
    copy[6] = 0;
    copy[7] = 74;
    return copy;
  }

  private static List<Path> files(Path dir) throws IOException {
    if (!Files.isDirectory(dir)) {
      return List.of();
    }
    try (var stream = Files.walk(dir)) {
      return stream.filter(Files::isRegularFile).toList();
    }
  }

  private static Path multiReleaseJar(Path jar, Path base, Path override) throws IOException {
    try (OutputStream out = Files.newOutputStream(jar);
        ZipOutputStream zip = new ZipOutputStream(out)) {
      String manifest = "Manifest-Version: 1.0\r\nMulti-Release: true\r\n\r\n";
      put(zip, "META-INF/MANIFEST.MF", manifest.getBytes(StandardCharsets.UTF_8));
      put(
          zip,
          "com/acme/sdk/Client.class",
          Files.readAllBytes(base.resolve("com/acme/sdk/Client.class")));
      put(
          zip,
          "META-INF/versions/" + OVERRIDE_RELEASE + "/com/acme/sdk/Client.class",
          Files.readAllBytes(override.resolve("com/acme/sdk/Client.class")));
    }
    return jar;
  }

  private static void put(ZipOutputStream zip, String name, byte[] bytes) throws IOException {
    try {
      zip.putNextEntry(new ZipEntry(name));
      zip.write(bytes);
      zip.closeEntry();
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }
}
