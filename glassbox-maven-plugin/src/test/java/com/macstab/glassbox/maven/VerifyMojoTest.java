/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.maven;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class VerifyMojoTest {

  @TempDir Path directory;

  @Test
  void aPlainJarIsCounted() throws IOException {
    Path jar = directory.resolve("plain.jar");
    Files.write(jar, zip(""));

    assertTrue(VerifyMojo.isVerifiedArchive(jar));
  }

  @Test
  void anExecutableJarWithALaunchScriptIsCounted() throws IOException {
    Path jar = directory.resolve("app.jar");
    Files.write(jar, zip("#!/bin/sh\nexec java -jar \"$0\"\n"));

    assertTrue(VerifyMojo.isVerifiedArchive(jar));
  }

  @Test
  void aFileThatIsNoArchiveIsNotCounted() throws IOException {
    Path pom = directory.resolve("shop.pom");
    Files.writeString(pom, "<project/>");
    Path fake = directory.resolve("fake.jar");
    Files.writeString(fake, "#!/bin/sh\n");

    assertFalse(VerifyMojo.isVerifiedArchive(pom));
    assertFalse(VerifyMojo.isVerifiedArchive(fake));
  }

  @Test
  void aConfiguredArchiveThatDoesNotExistIsNamedNotSkipped() throws IOException {
    Path jar = directory.resolve("dist.zip");
    Files.write(jar, zip(""));
    File typo = directory.resolve("dist-TYPO.zip").toFile();

    assertEquals(List.of(), VerifyMojo.missing(List.of(jar.toFile())));
    assertEquals(List.of(), VerifyMojo.missing(null));
    assertEquals(
        List.of(
            "GlassBox: additionalArtifacts entry does not exist as a file, so it was not checked: "
                + typo),
        VerifyMojo.missing(List.of(jar.toFile(), typo)));
    assertEquals(1, VerifyMojo.missing(List.of(directory.toFile())).size());
  }

  private static byte[] zip(String prefix) throws IOException {
    ByteArrayOutputStream out = new ByteArrayOutputStream();
    out.write(prefix.getBytes(StandardCharsets.UTF_8));
    try (ZipOutputStream zip = new ZipOutputStream(out)) {
      zip.putNextEntry(new ZipEntry("hello.txt"));
      zip.write("hello".getBytes(StandardCharsets.UTF_8));
      zip.closeEntry();
    }
    return out.toByteArray();
  }
}
