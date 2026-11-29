/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.core;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

import com.macstab.glassbox.rules.Diagnostic;
import com.macstab.glassbox.rules.Diagnostics;
import com.macstab.glassbox.rules.Policy;
import com.macstab.glassbox.rules.RuleId;

/**
 * GB0212: GlassBox's test API ({@code glassbox-api}, {@code @GlassBoxFor}) never reaches what is
 * shipped: not the runtime classpath of the main code, not a produced archive.
 */
public final class TestApiVerifier {

  /** The class that identifies the test API in a jar, a class directory or a fat jar. */
  private static final String MARKER = "com/macstab/glassbox/api/GlassBoxFor.class";

  private static final List<String> ROOTS = List.of("", "BOOT-INF/classes/", "WEB-INF/classes/");

  private TestApiVerifier() {}

  /**
   * Checks the main runtime classpath and the produced archives.
   *
   * @param mainRuntimeClasspath what the main code runs with
   * @param artifacts the produced archives
   * @param policy the policy that decides the severity
   * @return the findings
   */
  public static List<Diagnostic> verify(
      List<Path> mainRuntimeClasspath, List<Path> artifacts, Policy policy) {
    Diagnostics diagnostics = new Diagnostics(policy);
    for (Path entry : mainRuntimeClasspath) {
      if (contains(entry, false)) {
        diagnostics.report(
            RuleId.GB0212,
            entry.getFileName().toString(),
            "glassbox-api is on the runtime classpath of the main code; declare it for tests only"
                + " (testImplementation, <scope>test</scope>)");
      }
    }
    for (Path artifact : artifacts) {
      if (LeakVerifier.isArchive(artifact) && contains(artifact, true)) {
        diagnostics.report(
            RuleId.GB0212,
            artifact.getFileName().toString(),
            "the artifact contains glassbox-api; it is for tests only");
      }
    }
    return diagnostics.all();
  }

  private static boolean contains(Path entry, boolean nested) {
    try {
      if (Files.isDirectory(entry)) {
        return Files.isRegularFile(entry.resolve(MARKER));
      }
      if (!LeakVerifier.isArchive(entry)) {
        return false;
      }
      try (ZipFile zip = new ZipFile(entry.toFile())) {
        for (String root : ROOTS) {
          if (zip.getEntry(root + MARKER) != null) {
            return true;
          }
        }
        if (nested) {
          // Spring Boot and similar fat jars nest dependencies as jars.
          for (ZipEntry item : zip.stream().toList()) {
            if (item.getName().matches("(BOOT-INF|WEB-INF)/lib/glassbox-api-[^/]*\\.jar")) {
              return true;
            }
          }
        }
      }
      return false;
    } catch (IOException e) {
      throw new UncheckedIOException("Cannot read " + entry, e);
    }
  }
}
