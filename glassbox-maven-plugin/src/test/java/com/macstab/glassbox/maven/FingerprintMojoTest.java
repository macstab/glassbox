/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.maven;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.List;

import org.apache.maven.project.MavenProject;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.macstab.glassbox.rules.PolicyFiles;
import com.macstab.glassbox.rules.SourceFingerprint;

class FingerprintMojoTest {

  @TempDir Path directory;

  @Test
  void aSkippedBuildHandsNoFingerprintToTransform() {
    MavenProject project = new MavenProject();
    project.setFile(directory.resolve("pom.xml").toFile());
    RecordingLog log = new RecordingLog();
    FingerprintMojo mojo = new FingerprintMojo();
    mojo.project = project;
    mojo.workDirectory = directory.resolve("target/glassbox").toFile();
    mojo.skip = true;
    mojo.setLog(log);

    mojo.execute();

    assertNull(project.getContextValue(ContextKeys.FINGERPRINT));
    assertEquals(List.of("info: GlassBox: skipped (glassbox.skip)"), log.messages);
  }

  @Test
  void theFingerprintDigestsThePolicyAndTheProjectVersionBesideIt() throws Exception {
    MavenProject project = new MavenProject();
    project.setFile(directory.resolve("pom.xml").toFile());
    project.getBuild().setDirectory(directory.resolve("target").toString());
    Path workDir = Files.createDirectories(directory.resolve("target/glassbox"));
    Files.writeString(workDir.resolve("policy.json"), "{}");
    Files.writeString(workDir.resolve(PolicyFiles.VERSION_FILE), "1.9.0\n");
    FingerprintMojo mojo = new FingerprintMojo();
    mojo.project = project;
    mojo.workDirectory = workDir.toFile();
    mojo.setLog(new RecordingLog());

    mojo.execute();

    SourceFingerprint.Fingerprint fingerprint =
        (SourceFingerprint.Fingerprint) project.getContextValue(ContextKeys.FINGERPRINT);
    byte[] digested = "{}\u00001.9.0\n".getBytes(StandardCharsets.UTF_8);
    assertEquals(
        HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(digested)),
        fingerprint.policyDigest());
  }
}
