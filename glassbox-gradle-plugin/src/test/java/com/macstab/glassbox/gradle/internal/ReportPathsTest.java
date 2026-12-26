/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.gradle.internal;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Path;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.macstab.glassbox.rules.Json;

class ReportPathsTest {

  @TempDir Path dir;

  @Test
  void aFileBelowTheProjectBecomesRelative() {
    Path file = dir.resolve("src/main/java/Foo.java");
    String report =
        "{\"diagnostics\": [{\"rule\": \"GB0113\", \"file\": \""
            + escaped(file)
            + "\", \"line\": 3}]}";

    String result = ReportPaths.relativize(report, dir.toFile());

    assertThat(result).contains("\"file\": \"src/main/java/Foo.java\"").contains("\"line\": 3");
    assertThat(result).doesNotContain(dir.toString());
  }

  @Test
  void aFileElsewhereAndAnAlreadyRelativeFileStayAsTheyAre() {
    Path outside = dir.resolveSibling("elsewhere").resolve("Bar.java");
    String report =
        "{\"a\": {\"file\": \"" + escaped(outside) + "\"}, \"b\": {\"file\": \"rel/Baz.java\"}}";

    assertThat(Json.parse(ReportPaths.relativize(report, dir.toFile())))
        .isEqualTo(Json.parse(report));
  }

  @Test
  void otherValuesAreKeptAndOnlyFileKeysAreChanged() {
    Path inside = dir.resolve("x");
    String report =
        "{\"element\": \"" + escaped(inside) + "\", \"count\": 2, \"names\": [\"a\", \"b\"]}";

    assertThat(Json.parse(ReportPaths.relativize(report, dir.toFile())))
        .isEqualTo(Json.parse(report));
  }

  @Test
  void aFileValueThatIsNoTextIsConvertedLikeAnyOtherValue() {
    Path inside = dir.resolve("x");
    String report = "{\"file\": {\"element\": \"" + escaped(inside) + "\", \"file\": 7}}";

    assertThat(Json.parse(ReportPaths.relativize(report, dir.toFile())))
        .isEqualTo(Json.parse(report));
  }

  @Test
  void aFileThatIsNoValidPathStaysAsItIs() {
    String report = "{\"file\": \"bad\\u0000name\"}";

    assertThat(Json.parse(ReportPaths.relativize(report, dir.toFile())))
        .isEqualTo(Json.parse(report));
  }

  private static String escaped(Path path) {
    return path.toString().replace("\\", "\\\\");
  }
}
