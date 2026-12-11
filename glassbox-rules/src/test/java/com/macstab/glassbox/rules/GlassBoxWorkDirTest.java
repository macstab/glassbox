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

  @Test
  void aGlassboxDirectoryWrittenInAnAlreadyExistingBuildDirectoryIsFoundWithoutWaiting(
      @TempDir Path dir) throws Exception {
    // "out" already exists (and was scanned, without a "glassbox" child of its own) when a build
    // later writes "out/glassbox": that only changes "out"'s own modification time, not "dir"'s,
    // so the scan of "dir"'s children must not be the thing standing in the way of noticing it.
    Path out = Files.createDirectories(dir.resolve("out"));
    assertThat(GlassBoxWorkDir.candidates(dir)).isEmpty();

    Path custom = out.resolve("glassbox");
    Files.createDirectories(custom);

    assertThat(GlassBoxWorkDir.candidates(dir)).containsExactly(custom);
  }
}
