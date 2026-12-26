/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.core;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assumptions.assumeThat;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.Set;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class OutputFilesTest {

  private static final FileTime TIME = FileTime.fromMillis(1_000_000_000_000L);

  @TempDir Path dir;

  @Test
  void aFileInPlaceOfTheOutputDirectoryCannotBeCleaned() throws IOException {
    Path file = Files.writeString(dir.resolve("out"), "no directory");

    assertThatThrownBy(() -> OutputFiles.clean(file, Set.of()))
        .isInstanceOf(UncheckedIOException.class)
        .hasMessage("Cannot create " + file);
  }

  @Test
  void anUnreadableOutputDirectoryCannotBeCleaned() throws IOException {
    Path out = Files.createDirectories(dir.resolve("out"));
    Files.createDirectories(out.resolve("sub"));
    assumeThat(FileSystems.getDefault().supportedFileAttributeViews())
        .as("POSIX permissions on this file system")
        .contains("posix");
    Files.setPosixFilePermissions(out, PosixFilePermissions.fromString("---------"));
    try {
      assumeThat(Files.isReadable(out)).as("permissions are enforced").isFalse();

      assertThatThrownBy(() -> OutputFiles.clean(out, Set.of()))
          .isInstanceOf(UncheckedIOException.class)
          .hasMessage("Cannot clean " + out);
    } finally {
      Files.setPosixFilePermissions(out, PosixFilePermissions.fromString("rwx------"));
    }
  }

  @Test
  void aFileThatCannotBeWrittenNamesItsPath() throws IOException {
    Path blocker = Files.writeString(dir.resolve("blocker"), "a file, not a directory");
    Path source = Files.writeString(dir.resolve("source"), "x");

    assertThatThrownBy(
            () -> OutputFiles.write(blocker.resolve("target"), out -> out.write(1), source))
        .isInstanceOf(UncheckedIOException.class)
        .hasMessage("Cannot write " + blocker.resolve("target"));
  }

  @Test
  void contentThatFailsToWriteFailsTheWrite() throws IOException {
    Path source = Files.writeString(dir.resolve("source"), "x");
    Path target = dir.resolve("target");

    assertThatThrownBy(() ->
            OutputFiles.write(
                target,
                out -> {
                  throw new IOException("broken");
                },
                source))
        .isInstanceOf(UncheckedIOException.class)
        .hasMessage("Cannot write " + target);
    assertThat(target).doesNotExist();
  }

  @Test
  void aFileThatCannotBeCopiedNamesBothPaths() {
    Path source = dir.resolve("missing");
    Path target = dir.resolve("target");

    assertThatThrownBy(() -> OutputFiles.copy(source, target))
        .isInstanceOf(UncheckedIOException.class)
        .hasMessage("Cannot copy " + source + " to " + target);
  }

  @Test
  void aWrittenAndACopiedFileCarryTheModificationTimeOfTheirInput() throws IOException {
    Path source = Files.writeString(dir.resolve("source"), "x");
    Files.setLastModifiedTime(source, TIME);

    OutputFiles.write(dir.resolve("a/written"), out -> out.write('x'), source);
    OutputFiles.copy(source, dir.resolve("b/copied"));

    assertThat(Files.getLastModifiedTime(dir.resolve("a/written"))).isEqualTo(TIME);
    assertThat(Files.getLastModifiedTime(dir.resolve("b/copied"))).isEqualTo(TIME);
    assertThat(OutputFiles.relative(dir, dir.resolve("a/written"))).isEqualTo("a/written");
  }
}
