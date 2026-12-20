/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.gradle.internal;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ArchiveInputsTest {

  @TempDir Path dir;

  private Path glassbox;
  private Path policy;
  private Path opened;
  private Path original;

  @BeforeEach
  void directories() throws IOException {
    glassbox = Files.createDirectories(dir.resolve("build/glassbox"));
    policy = Files.writeString(glassbox.resolve("policy.json"), "{}");
    opened = Files.createDirectories(dir.resolve("build/glassbox/opened"));
    original = Files.createDirectories(dir.resolve("build/classes"));
  }

  private boolean packs(Path... inputs) {
    return ArchiveInputs.packsGlassBoxFiles(
        List.of(inputs).stream().map(Path::toFile).toList(),
        glassbox,
        policy,
        List.of(original),
        List.of(opened));
  }

  private Path write(Path file, String content) throws IOException {
    Files.createDirectories(file.getParent());
    return Files.writeString(file, content);
  }

  @Test
  void onlyThePolicyAndOtherFilesPackNothingOfGlassBox() throws IOException {
    Path jar = write(dir.resolve("libs/app.jar"), "jar");
    Path script = write(dir.resolve("bin/app.sh"), "#!/bin/sh");

    assertThat(packs(policy, jar, script)).isFalse();
  }

  @Test
  void aFileUnderTheGlassBoxDirectoryIsGlassBoxsOwn() throws IOException {
    Path generated = write(opened.resolve("A.class"), "bytes");

    assertThat(packs(policy, generated)).isTrue();
  }

  @Test
  void aLooseClassThatCopiesAnOpenedClassIsGlassBoxsOwn() throws IOException {
    write(original.resolve("com/acme/A.class"), "original bytes");
    write(opened.resolve("com/acme/A.class"), "opened bytes");
    Path staged = write(dir.resolve("build/staging/com/acme/A.class"), "opened bytes");

    assertThat(packs(policy, staged)).isTrue();
  }

  @Test
  void aLooseClassThatDiffersFromEveryOpenedClassIsNot() throws IOException {
    write(original.resolve("com/acme/A.class"), "original bytes");
    write(opened.resolve("com/acme/A.class"), "opened bytes");
    Path other = write(dir.resolve("build/other/com/acme/A.class"), "other bytes");

    assertThat(packs(policy, other)).isFalse();
  }

  @Test
  void aLooseClassThatGlassBoxCopiedUntouchedIsNotOpened() throws IOException {
    write(original.resolve("com/acme/A.class"), "same bytes");
    write(opened.resolve("com/acme/A.class"), "same bytes");
    Path tarred = write(dir.resolve("build/classes-copy/com/acme/A.class"), "same bytes");

    assertThat(packs(policy, tarred)).isFalse();
  }

  @Test
  void aLooseClassIsNotOpenedWhenNoOpenedClassesExist() throws IOException {
    Path other = write(dir.resolve("build/other/B.class"), "bytes");

    assertThat(
            ArchiveInputs.packsGlassBoxFiles(
                List.of(other.toFile()),
                glassbox,
                policy,
                List.of(original),
                List.of(dir.resolve("missing"))))
        .isFalse();
  }

  @Test
  void aMissingOrNonClassInputIsIgnored() throws IOException {
    write(original.resolve("A.class"), "original");
    write(opened.resolve("A.class"), "bytes");
    File missingClass = dir.resolve("gone/A.class").toFile();
    Path text = write(dir.resolve("notes/A.txt"), "bytes");

    assertThat(
            ArchiveInputs.packsGlassBoxFiles(
                List.of(missingClass, text.toFile()),
                glassbox,
                policy,
                List.of(original),
                List.of(opened)))
        .isFalse();
  }
}
