/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.rules;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class GlassBoxWorkDirTest {

  @Test
  void aCustomBuildDirectoryWrittenAfterAFirstMissIsFoundWithoutWaiting(@TempDir Path dir)
      throws Exception {
    assertThat(GlassBoxWorkDir.candidates(dir)).isEmpty();

    Path custom = dir.resolve("out/glassbox");
    Files.createDirectories(custom);

    assertThat(GlassBoxWorkDir.candidates(dir)).containsExactly(custom);
  }
}
