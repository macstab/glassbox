/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.maven;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.nio.file.Path;
import java.util.List;

import org.apache.maven.project.MavenProject;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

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
}
