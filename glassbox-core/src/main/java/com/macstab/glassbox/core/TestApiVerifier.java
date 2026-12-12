/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.core;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

import com.macstab.glassbox.rules.Diagnostic;
import com.macstab.glassbox.rules.Diagnostics;
import com.macstab.glassbox.rules.Policy;
import com.macstab.glassbox.rules.RuleId;
import com.macstab.glassbox.rules.Severity;

/**
 * GB0212: GlassBox's test API ({@code glassbox-api}, {@code @GlassBoxFor}) and its engine ({@code
 * glassbox-core}, {@code glassbox-javac}, {@code glassbox-rules}) never reach what is shipped: not
 * the runtime classpath of the main code, not a produced archive. Only {@code glassbox-annotation}
 * belongs to the main code; the build plugins bring the engine themselves.
 */
public final class TestApiVerifier {

  private static final String ENGINE =
      "it is GlassBox's engine, which runs in the build only; remove the dependency, the GlassBox"
          + " Gradle and Maven plugins bring it themselves (only glassbox-annotation belongs to the"
          + " main code)";

  /** A GlassBox library that must not be shipped, identified by one of its classes. */
  private record Library(String name, String marker, String advice) {}

  private static final List<Library> LIBRARIES =
      List.of(
          new Library(
              "glassbox-api",
              "com/macstab/glassbox/api/GlassBoxFor.class",
              "it is GlassBox's test API; declare it for tests only (testImplementation,"
                  + " <scope>test</scope>)"),
          new Library(
              "glassbox-core", "com/macstab/glassbox/core/GlassBoxTransformer.class", ENGINE),
          new Library("glassbox-javac", "com/macstab/glassbox/javac/GlassBoxPlugin.class", ENGINE),
          new Library("glassbox-rules", "com/macstab/glassbox/rules/RuleId.class", ENGINE));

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
      for (Library library : found(entry, false)) {
        diagnostics.report(
            RuleId.GB0212,
            entry.getFileName().toString(),
            library.name() + " is on the runtime classpath of the main code; " + library.advice());
      }
    }
    for (Path artifact : artifacts) {
      if (!LeakVerifier.isArchive(artifact)) {
        continue;
      }
      for (Library library : found(artifact, true)) {
        diagnostics.report(
            RuleId.GB0212,
            artifact.getFileName().toString(),
            "the artifact contains " + library.name() + "; " + library.advice());
      }
    }
    return diagnostics.all();
  }

  /**
   * The findings as warnings, for builds that allow GlassBox in the main code explicitly.
   *
   * @param findings the findings of {@link #verify}
   * @return the same findings with severity {@code WARN}
   */
  public static List<Diagnostic> asWarnings(List<Diagnostic> findings) {
    return findings.stream()
        .map(d -> new Diagnostic(d.rule(), Severity.WARN, d.element(), d.message(), d.location()))
        .toList();
  }

  private static List<Library> found(Path entry, boolean nested) {
    List<Library> result = new ArrayList<>();
    for (Library library : LIBRARIES) {
      if (contains(entry, library, nested)) {
        result.add(library);
      }
    }
    return result;
  }

  private static boolean contains(Path entry, Library library, boolean nested) {
    try {
      if (Files.isDirectory(entry)) {
        return Files.isRegularFile(entry.resolve(library.marker()));
      }
      if (!LeakVerifier.isArchive(entry)) {
        return false;
      }
      try (ZipFile zip = new ZipFile(entry.toFile())) {
        for (String root : ROOTS) {
          if (zip.getEntry(root + library.marker()) != null) {
            return true;
          }
        }
        if (nested) {
          // Spring Boot and similar fat jars nest dependencies as jars.
          for (ZipEntry item : zip.stream().toList()) {
            if (item.getName()
                .matches(
                    "(BOOT-INF|WEB-INF)/lib(-provided)?/" + library.name() + "-[0-9][^/]*\\.jar")) {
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
