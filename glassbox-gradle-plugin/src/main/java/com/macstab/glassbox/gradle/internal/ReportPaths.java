/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.gradle.internal;

import java.io.File;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.macstab.glassbox.rules.Json;

/**
 * Makes the source files a report names relative to the project directory. The report of {@code
 * glassboxClasses} is part of a cacheable task's outputs: an absolute path in it would tie a cache
 * entry to the directory it was built in. Consumers that print a path resolve it against the
 * project directory.
 */
final class ReportPaths {

  private ReportPaths() {}

  /**
   * The report with every {@code file} below the project directory made relative to it; files
   * elsewhere and relative files stay as they are.
   */
  static String relativize(String report, File projectDir) {
    return Json.write(convert(Json.parse(report), projectDir.toPath()));
  }

  private static Object convert(Object value, Path projectDir) {
    if (value instanceof Map<?, ?> map) {
      Map<String, Object> result = new LinkedHashMap<>();
      for (Map.Entry<?, ?> entry : map.entrySet()) {
        String key = String.valueOf(entry.getKey());
        Object child = entry.getValue();
        result.put(
            key,
            key.equals("file") && child instanceof String file
                ? relative(file, projectDir)
                : convert(child, projectDir));
      }
      return result;
    }
    if (value instanceof List<?> list) {
      List<Object> result = new ArrayList<>();
      for (Object child : list) {
        result.add(convert(child, projectDir));
      }
      return result;
    }
    return value;
  }

  private static String relative(String file, Path projectDir) {
    try {
      Path path = Path.of(file);
      return path.isAbsolute() && path.startsWith(projectDir)
          ? FileSupport.relative(projectDir.toFile(), path.toFile())
          : file;
    } catch (InvalidPathException e) {
      return file;
    }
  }
}
