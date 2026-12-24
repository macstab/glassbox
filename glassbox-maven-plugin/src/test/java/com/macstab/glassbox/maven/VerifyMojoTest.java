/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.maven;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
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

import org.apache.maven.artifact.Artifact;
import org.apache.maven.artifact.DefaultArtifact;
import org.apache.maven.artifact.handler.DefaultArtifactHandler;
import org.apache.maven.plugin.MojoFailureException;
import org.apache.maven.project.MavenProject;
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

  @Test
  void artifactsWithoutAnArchiveFileAreNotVerified() throws Exception {
    MavenProject project = new MavenProject();
    project.setArtifactId("shop");
    project.setVersion("1.0.0");
    project.setFile(directory.resolve("pom.xml").toFile());
    project.getBuild().setOutputDirectory(directory.resolve("classes").toString());
    // The main artifact before package has no file; an attached one may name a directory.
    project.setArtifact(artifact("jar", null));
    project.addAttachedArtifact(artifact("test-jar", directory.toFile()));
    RecordingLog log = new RecordingLog();
    VerifyMojo mojo = new VerifyMojo();
    mojo.project = project;
    // No transform ran in this build: the configured opened classes are checked.
    mojo.openedClasses = directory.resolve("glassbox-classes").toFile();
    mojo.workDirectory = directory.resolve("glassbox").toFile();
    mojo.allowGlassBoxInMain = Boolean.FALSE;
    mojo.setLog(log);

    mojo.execute();

    assertTrue(log.at("info").contains("GlassBox: verified 0 archive(s)"), log.messages.toString());
    assertEquals(Boolean.TRUE, project.getContextValue(ContextKeys.VERIFIED));
  }

  @Test
  void theWarningsAboutChecksTurnedOffAppearOncePerProjectAndBuild() throws Exception {
    MavenProject project = new MavenProject();
    project.setArtifactId("shop");
    project.setFile(directory.resolve("pom.xml").toFile());
    project.getBuild().setOutputDirectory(directory.resolve("classes").toString());
    RecordingLog log = new RecordingLog();
    // Two verify executions of the same project, both with failOnLeak = false (the field default
    // here) and allowGlassBoxInMain = true.
    for (int run = 0; run < 2; run++) {
      VerifyMojo mojo = new VerifyMojo();
      mojo.project = project;
      mojo.openedClasses = directory.resolve("glassbox-classes").toFile();
      mojo.workDirectory = directory.resolve("glassbox").toFile();
      mojo.allowGlassBoxInMain = Boolean.TRUE;
      mojo.setLog(log);
      mojo.execute();
    }

    assertEquals(
        List.of(DisabledChecks.LEAK_CHECK, DisabledChecks.TEST_API_CHECK),
        log.at("warn").stream().filter(m -> m.contains("disabled")).toList());
  }

  @Test
  void aProjectTheExtensionSkippedFailsTheVerifyThatRunsAnyway() {
    MavenProject project = new MavenProject();
    project.setArtifactId("shop");
    project.setContextValue(ContextKeys.SKIPPED, Boolean.TRUE);
    VerifyMojo mojo = new VerifyMojo();
    mojo.project = project;
    mojo.setLog(new RecordingLog());

    MojoFailureException e = assertThrows(MojoFailureException.class, mojo::execute);

    assertTrue(e.getMessage().startsWith("GlassBox: glassbox:verify runs with skip = false"));
    assertNull(project.getContextValue(ContextKeys.VERIFIED));
  }

  private static Artifact artifact(String type, File file) {
    Artifact artifact =
        new DefaultArtifact(
            "org.acme", "shop", "1.0.0", "compile", type, null, new DefaultArtifactHandler(type));
    artifact.setFile(file);
    return artifact;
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
