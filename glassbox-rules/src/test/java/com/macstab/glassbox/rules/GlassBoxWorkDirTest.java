/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.rules;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.nio.file.attribute.PosixFilePermission;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.Set;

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

  @Test
  void aFolderCreatedInTheSameTimestampTickAsTheScanIsStillFound(@TempDir Path dir)
      throws Exception {
    // On a file system with 1-2 s timestamps the folder a build creates right after a scan leaves
    // the directory's modification time unchanged; a scan of a time that recent is not trusted.
    FileTime tick = Files.getLastModifiedTime(dir);
    assertThat(GlassBoxWorkDir.candidates(dir)).isEmpty();

    Path custom = Files.createDirectories(dir.resolve("out/glassbox"));
    Files.setLastModifiedTime(dir, tick);

    assertThat(GlassBoxWorkDir.candidates(dir)).containsExactly(custom);
  }

  @Test
  void aDirectoryThatCannotBeListedStillYieldsTheDefaults(@TempDir Path dir) throws Exception {
    Path defaultDir = Files.createDirectories(dir.resolve("build/glassbox"));
    assumeTrue(
        FileSystems.getDefault().supportedFileAttributeViews().contains("posix"),
        "no POSIX permissions on this file system");
    Set<PosixFilePermission> before = Files.getPosixFilePermissions(dir);
    // Searchable but not listable: the defaults are found by path, the custom scan cannot list.
    Files.setPosixFilePermissions(dir, PosixFilePermissions.fromString("--x------"));
    try {
      assumeTrue(!Files.isReadable(dir), "permissions do not bind this user (root?)");

      assertThat(GlassBoxWorkDir.candidates(dir)).containsExactly(defaultDir);
    } finally {
      Files.setPosixFilePermissions(dir, before);
    }
  }

  @Test
  void aCandidateThatVanishedSortsAsOldest(@TempDir Path dir) throws Exception {
    Path present = Files.createDirectories(dir.resolve("out/glassbox"));

    assertThat(GlassBoxWorkDir.modified(dir.resolve("gone/glassbox"))).isEqualTo(-1);
    assertThat(GlassBoxWorkDir.modified(present))
        .isEqualTo(Files.getLastModifiedTime(present).toMillis());
  }
}
