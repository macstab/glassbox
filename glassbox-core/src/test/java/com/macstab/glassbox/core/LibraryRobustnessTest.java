/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.core;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import org.assertj.core.groups.Tuple;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.macstab.glassbox.rules.Declaration;
import com.macstab.glassbox.rules.Diagnostic;
import com.macstab.glassbox.rules.Policy;
import com.macstab.glassbox.rules.RuleId;
import com.macstab.glassbox.rules.Severity;

/**
 * A broken class of a library is skipped with a finding; only a broken class that a
 * {@code @GlassBoxFor} opens fails the build.
 */
class LibraryRobustnessTest {

  private static final Map<String, String> LIBRARY =
      Map.of(
          "com/acme/sdk/Client.java",
          """
          package com.acme.sdk;
          public class Client {
            private int retries;
          }
          """);

  @TempDir Path dir;
  private byte[] client;

  @BeforeEach
  void compileLibrary() throws IOException {
    Path classes = Fixtures.compile(dir.resolve("lib"), 17, LIBRARY);
    client = Files.readAllBytes(classes.resolve("com/acme/sdk/Client.class"));
  }

  @Test
  void aFileThatIsNoClassFileIsSkippedWithAWarning() throws IOException {
    Path jar =
        jar(
            Map.of(
                "com/acme/sdk/Client.class",
                client,
                "com/acme/sdk/Broken.class",
                new byte[] {0, 1, 2}));

    LibraryReport report = transform(jar, Policy.defaults());

    assertSkippedWithWarning(report, "sdk.jar!/com/acme/sdk/Broken.class");
  }

  @Test
  void aTruncatedClassFileIsSkippedWithAWarning() throws IOException {
    Path jar =
        jar(
            Map.of(
                "com/acme/sdk/Client.class",
                client,
                "com/acme/sdk/Truncated.class",
                Arrays.copyOf(client, 40)));

    LibraryReport report = transform(jar, Policy.defaults());

    assertSkippedWithWarning(report, "sdk.jar!/com/acme/sdk/Truncated.class");
  }

  @Test
  void aTooNewVersionedClassThatIsNotTheOpenedTypeIsSkippedWithAWarning() throws IOException {
    Path jar =
        jar(
            Map.of(
                "META-INF/MANIFEST.MF",
                "Manifest-Version: 1.0\r\nMulti-Release: true\r\n\r\n"
                    .getBytes(StandardCharsets.UTF_8),
                "com/acme/sdk/Client.class",
                client,
                "META-INF/versions/30/com/acme/sdk/Other.class",
                tooNew(client)));

    LibraryReport report = transform(jar, Policy.defaults());

    assertSkippedWithWarning(report, "sdk.jar!/META-INF/versions/30/com/acme/sdk/Other.class");
  }

  @Test
  void aBrokenClassThatTheDeclarationOpensStaysAnError() throws IOException {
    Path jar = jar(Map.of("com/acme/sdk/Client.class", Arrays.copyOf(client, 40)));

    LibraryReport report = transform(jar, Policy.defaults());

    assertThat(report.diagnostics())
        .extracting(Diagnostic::rule, Diagnostic::severity, Diagnostic::element)
        .containsExactly(
            Tuple.tuple(RuleId.GB0303, Severity.ERROR, "sdk.jar!/com/acme/sdk/Client.class"));
    assertThat(Fixtures.files(dir.resolve("out"))).isEmpty();
  }

  @Test
  void aSkippedDeclarationIsStillReportedWhenTheRuleIsSwitchedOff() throws IOException {
    Path jar = jar(Map.of("com/acme/sdk/Client.class", tooNew(client)));
    Policy off = Policy.builder().severity(RuleId.GB0303, Severity.NONE).build();

    LibraryReport report = transform(jar, off);

    assertThat(report.hasErrors()).isFalse();
    assertThat(report.diagnostics())
        .singleElement()
        .satisfies(d -> {
          assertThat(d.severity()).isEqualTo(Severity.WARN);
          assertThat(d.message()).contains("skipped").contains("opens nothing");
        });
  }

  @Test
  void aSkippedClassIsNotReportedTwiceWhenTheRuleIsOn() throws IOException {
    Path jar = jar(Map.of("com/acme/sdk/Client.class", tooNew(client)));

    LibraryReport report = transform(jar, Policy.defaults());

    assertThat(report.diagnostics()).extracting(Diagnostic::rule).containsExactly(RuleId.GB0303);
  }

  private void assertSkippedWithWarning(LibraryReport report, String element) {
    assertThat(report.hasErrors()).as(report.diagnostics().toString()).isFalse();
    assertThat(report.diagnostics())
        .extracting(Diagnostic::rule, Diagnostic::severity, Diagnostic::element)
        .containsExactly(Tuple.tuple(RuleId.GB0303, Severity.WARN, element));
    assertThat(report.diagnostics().get(0).message()).contains("skipped");
    assertThat(Fixtures.files(dir.resolve("out")).keySet())
        .contains("opened/com/acme/sdk/Client.class");
  }

  private LibraryReport transform(Path jar, Policy policy) {
    return LibraryTransformer.transform(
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
        Options.defaults().withPolicy(policy));
  }

  private static byte[] tooNew(byte[] classFile) {
    byte[] copy = classFile.clone();
    copy[6] = 0;
    copy[7] = 74;
    return copy;
  }

  private Path jar(Map<String, byte[]> entries) throws IOException {
    Path jar = dir.resolve("sdk.jar");
    try (OutputStream out = Files.newOutputStream(jar);
        ZipOutputStream zip = new ZipOutputStream(out)) {
      for (Map.Entry<String, byte[]> entry : new LinkedHashMap<>(entries).entrySet()) {
        zip.putNextEntry(new ZipEntry(entry.getKey()));
        zip.write(entry.getValue());
        zip.closeEntry();
      }
    }
    return jar;
  }
}
