/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.gradle.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.File;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class FileSupportTest {

  @TempDir Path dir;

  @Test
  void aPathBelowTheBaseIsRelativeWithForwardSlashes() {
    File base = dir.toFile();

    assertThat(FileSupport.relative(base, dir.resolve("build").resolve("glassbox").toFile()))
        .isEqualTo("build/glassbox");
  }

  @Test
  void aPathOutsideTheBaseStepsOutOfIt() {
    File base = dir.resolve("project").toFile();

    assertThat(FileSupport.relative(base, dir.resolve("other").toFile())).isEqualTo("../other");
  }

  @Test
  void aTargetWithoutARelativePathToTheBaseStaysAbsoluteWithForwardSlashes() {
    File relativeBase = new File("project");
    File target = dir.resolve("build").toFile();

    assertThat(FileSupport.relative(relativeBase, target))
        .isEqualTo(target.getAbsolutePath().replace('\\', '/'));
  }

  @Test
  void aWriteCreatesTheParentsAndTheReadBringsTheTextBack() {
    Path file = dir.resolve("a/b/file.txt");

    FileSupport.write(file, "für");

    assertThat(FileSupport.read(file)).isEqualTo("für");
    assertThat(FileSupport.readLines(file)).containsExactly("für");
  }

  @Test
  void aFailedReadNamesTheFile() {
    Path missing = dir.resolve("missing.txt");

    assertThatThrownBy(() -> FileSupport.read(missing))
        .isInstanceOf(UncheckedIOException.class)
        .hasMessageContaining("GlassBox: cannot read " + missing);
  }

  @Test
  void aFailedReadOfBytesOrLinesNamesTheFile() {
    Path missing = dir.resolve("missing.bin");

    assertThatThrownBy(() -> FileSupport.readBytes(missing))
        .isInstanceOf(UncheckedIOException.class)
        .hasMessageContaining("GlassBox: cannot read " + missing);
    assertThatThrownBy(() -> FileSupport.readLines(missing))
        .isInstanceOf(UncheckedIOException.class)
        .hasMessageContaining("GlassBox: cannot read " + missing);
  }

  @Test
  void aFailedWriteNamesTheFile() throws Exception {
    Path blocker = Files.writeString(dir.resolve("blocker"), "a file, not a directory");
    Path file = blocker.resolve("file.txt");

    assertThatThrownBy(() -> FileSupport.write(file, "x"))
        .isInstanceOf(UncheckedIOException.class)
        .hasMessageContaining("GlassBox: cannot write " + file);
  }
}
