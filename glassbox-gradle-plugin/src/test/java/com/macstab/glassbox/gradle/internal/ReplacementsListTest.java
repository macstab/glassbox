/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.gradle.internal;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ReplacementsListTest {

  @TempDir Path dir;

  @Test
  void aMissingListHasNoPairs() {
    assertThat(GlassBoxLibrariesTask.readPairs(dir.resolve("none").toFile())).isEmpty();
  }

  @Test
  void theListReadsOriginalToCopyInOrderAndSkipsLinesWithoutATab() throws Exception {
    Path list = dir.resolve("test.replaced");
    Files.writeString(list, "/a/one.jar\t/c/one\n\nnot a pair\n/a/two\t/c/two\n");

    Map<File, File> pairs = GlassBoxLibrariesTask.readPairs(list.toFile());

    assertThat(pairs)
        .containsExactly(
            Map.entry(new File("/a/one.jar"), new File("/c/one")),
            Map.entry(new File("/a/two"), new File("/c/two")));
  }
}
