/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.core;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipException;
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

  /** How many archives deep a nested archive is read for a library. */
  private static final int MAX_NESTING = 3;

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
      if (!LeakVerifier.isArchive(artifact)
          && !LeakVerifier.isExecutableArchiveCandidate(artifact)) {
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
    try {
      if (Files.isDirectory(entry)) {
        return LIBRARIES.stream()
            .filter(library -> Files.isRegularFile(entry.resolve(library.marker())))
            .toList();
      }
      if (!isZipCandidate(entry)) {
        return List.of();
      }
      boolean signed = LeakVerifier.isArchive(entry);
      Set<Library> found = new HashSet<>();
      ZipFile opened;
      try {
        opened = new ZipFile(entry.toFile());
      } catch (ZipException e) {
        if (signed) {
          throw e;
        }
        // Named or started like an archive, but no zip behind it: nothing to find in it.
        return List.of();
      }
      try (ZipFile zip = opened) {
        collect(zip, nested, 0, found);
      }
      return LIBRARIES.stream().filter(found::contains).toList();
    } catch (IOException e) {
      throw new UncheckedIOException("Cannot read " + entry + ": " + LeakVerifier.reasonOf(e), e);
    }
  }

  /**
   * A file that may be read as a zip: one that starts with a zip signature, or an executable jar
   * with a launch script before the zip data, which {@link ZipFile} reads anyway. A path that does
   * not exist (an output directory the build did not create) is none.
   */
  private static boolean isZipCandidate(Path file) {
    return Files.isRegularFile(file)
        && (LeakVerifier.isArchive(file) || LeakVerifier.isExecutableArchiveCandidate(file));
  }

  /**
   * Adds the libraries an archive contains. An archive that is nested also finds a library by the
   * name of a nested jar (Spring Boot and similar fat jars) and by the content of every nested
   * archive, at most {@link #MAX_NESTING} levels deep: an enterprise archive's {@code lib/} or a
   * distribution's {@code lib/} names its jars as it likes.
   */
  private static void collect(ZipFile zip, boolean nested, int depth, Set<Library> found)
      throws IOException {
    for (Library library : LIBRARIES) {
      for (String root : ROOTS) {
        if (zip.getEntry(root + library.marker()) != null) {
          found.add(library);
        }
      }
    }
    if (!nested) {
      return;
    }
    for (ZipEntry item : zip.stream().toList()) {
      String name = item.getName();
      for (Library library : LIBRARIES) {
        if (name.matches(
            "(BOOT-INF|WEB-INF)/lib(-provided)?/" + library.name() + "-[0-9][^/]*\\.jar")) {
          found.add(library);
        }
      }
      if (depth < MAX_NESTING && !item.isDirectory() && LeakVerifier.isNestedArchiveName(name)) {
        collectNested(zip, item, depth + 1, found);
      }
    }
  }

  /**
   * An archive that cannot be read as a zip is treated as not containing anything. Only a failure
   * reading the archive being scanned counts as such; a failure writing the temporary copy (disk
   * full, temp directory not writable) is an error of this build, not a verdict, and is thrown.
   */
  private static void collectNested(ZipFile zip, ZipEntry item, int depth, Set<Library> found)
      throws IOException {
    Path temp;
    try {
      temp = Files.createTempFile("glassbox-nested-", ".zip");
    } catch (IOException e) {
      throw cannotWrite(item, e);
    }
    try {
      if (!copyEntry(zip, item, temp)) {
        return;
      }
      ZipFile inner;
      try {
        inner = new ZipFile(temp.toFile());
      } catch (IOException e) {
        // Not readable as a zip, though it is named like one: there is nothing to find in it.
        return;
      }
      try (inner) {
        collect(inner, true, depth, found);
      }
    } finally {
      Files.deleteIfExists(temp);
    }
  }

  private static UncheckedIOException cannotWrite(ZipEntry item, IOException cause) {
    return new UncheckedIOException(
        "Cannot write the temporary copy of " + item.getName() + " (is java.io.tmpdir writable?)",
        cause);
  }

  /**
   * Copies an entry to a file; {@code false} if the entry's data cannot be read. Failing to open,
   * write or close the file throws. Opening the entry itself does not fail for a bad entry: {@link
   * ZipFile} checks every entry header when it opens the archive, reading the data checks the rest.
   */
  static boolean copyEntry(ZipFile zip, ZipEntry item, Path target) {
    try (InputStream in = zip.getInputStream(item);
        OutputStream out = Files.newOutputStream(target)) {
      return copy(in, out);
    } catch (IOException e) {
      throw cannotWrite(item, e);
    }
  }

  /** Copies to the end of the input; {@code false} if reading fails, writing errors throw. */
  private static boolean copy(InputStream in, OutputStream out) throws IOException {
    byte[] buffer = new byte[8192];
    while (true) {
      int read;
      try {
        read = in.read(buffer);
      } catch (IOException e) {
        return false;
      }
      if (read < 0) {
        return true;
      }
      out.write(buffer, 0, read);
    }
  }
}
