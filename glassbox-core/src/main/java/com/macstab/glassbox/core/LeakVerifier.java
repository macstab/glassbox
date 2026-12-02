/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.core;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Enumeration;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

import org.jspecify.annotations.Nullable;

import com.macstab.glassbox.core.internal.AccessSummary;
import com.macstab.glassbox.rules.Diagnostic;
import com.macstab.glassbox.rules.Diagnostics;
import com.macstab.glassbox.rules.Policy;
import com.macstab.glassbox.rules.RuleId;

/**
 * Proves that no opened class reached a produced artifact ({@link RuleId#GB0601}).
 *
 * <p>For every class entry of every artifact:
 *
 * <ul>
 *   <li>it must not be the opened version of a class,
 *   <li>if it has the name of an opened class, none of its access flags may be wider than in the
 *       compiler output (this also catches repackaged or relocated copies),
 *   <li>in the main artifact it must be byte-identical to the compiler output; {@code
 *       module-info.class} is excluded, because packaging tools add attributes to it.
 * </ul>
 *
 * <p>Only zip-based archives are read; other files are skipped.
 *
 * <p>Entries below {@code BOOT-INF/classes/} and {@code WEB-INF/classes/} are compared by their
 * class path, so Spring Boot jars and wars are covered.
 */
public final class LeakVerifier {

  private static final List<String> CLASS_ROOTS = List.of("BOOT-INF/classes/", "WEB-INF/classes/");

  private LeakVerifier() {}

  /**
   * Verifies artifacts.
   *
   * @param originalDirs the compiler output of the main code
   * @param transformedDir the output of {@link GlassBoxTransformer}
   * @param artifacts the produced jar, war or zip files to check; missing files are skipped
   * @param mainArtifact the main jar, compared byte for byte with the compiler output; may be
   *     {@code null}
   * @param policy the policy that decides the severity of {@link RuleId#GB0601}
   * @return the leaks found, ordered by artifact and entry
   */
  public static List<Diagnostic> verify(
      List<Path> originalDirs,
      Path transformedDir,
      List<Path> artifacts,
      @Nullable Path mainArtifact,
      Policy policy) {
    return verify(originalDirs, List.of(transformedDir), artifacts, mainArtifact, policy);
  }

  /**
   * Verifies artifacts against several opened class trees, for example the opened main classes and
   * the opened library classes ({@link LibraryTransformer} writes the opened library classes and
   * their originals to separate directories).
   *
   * @param originalDirs the original classes: the compiler output and the original library classes
   * @param openedDirs the opened classes
   * @param artifacts the produced jar, war or zip files to check; missing files are skipped
   * @param mainArtifact the main jar, compared byte for byte with the compiler output; may be
   *     {@code null}
   * @param policy the policy that decides the severity of {@link RuleId#GB0601}
   * @return the leaks found, ordered by artifact and entry
   */
  public static List<Diagnostic> verify(
      List<Path> originalDirs,
      List<Path> openedDirs,
      List<Path> artifacts,
      @Nullable Path mainArtifact,
      Policy policy) {
    Map<String, byte[]> originals = new TreeMap<>();
    for (Path dir : originalDirs) {
      originals.putAll(classes(dir));
    }
    Map<String, byte[]> opened = new TreeMap<>();
    for (Path dir : openedDirs) {
      classes(dir)
          .forEach((name, bytes) -> {
            byte[] original = originals.get(name);
            if (original != null && !Arrays.equals(original, bytes)) {
              opened.put(name, bytes);
            }
          });
    }
    Diagnostics diagnostics = new Diagnostics(policy);
    for (Path artifact : artifacts.stream().sorted().distinct().toList()) {
      if (isArchive(artifact)) {
        boolean main =
            mainArtifact != null
                && artifact
                    .toAbsolutePath()
                    .normalize()
                    .equals(mainArtifact.toAbsolutePath().normalize());
        verifyArtifact(artifact, main, originals, opened, diagnostics);
      }
    }
    return diagnostics.all().stream().sorted(Diagnostic.ORDER).toList();
  }

  private static void verifyArtifact(
      Path artifact,
      boolean main,
      Map<String, byte[]> originals,
      Map<String, byte[]> opened,
      Diagnostics diagnostics) {
    String artifactName = artifact.getFileName().toString();
    try (ZipFile zip = new ZipFile(artifact.toFile())) {
      Enumeration<? extends ZipEntry> entries = zip.entries();
      while (entries.hasMoreElements()) {
        ZipEntry entry = entries.nextElement();
        if (entry.isDirectory() || !entry.getName().endsWith(".class")) {
          continue;
        }
        String name = classPath(entry.getName());
        byte[] bytes;
        try (InputStream in = zip.getInputStream(entry)) {
          bytes = in.readAllBytes();
        }
        String location = artifactName + "!/" + entry.getName();
        byte[] openedBytes = opened.get(name);
        byte[] original = originals.get(name);
        if (openedBytes != null && Arrays.equals(openedBytes, bytes)) {
          diagnostics.report(
              RuleId.GB0601,
              location,
              "the artifact contains the GlassBox-opened version of "
                  + name
                  + "; opened classes must only be used by tests");
        } else if (openedBytes != null
            && original != null
            && !Arrays.equals(original, bytes)
            && AccessSummary.of(bytes).widens(AccessSummary.of(original))) {
          diagnostics.report(
              RuleId.GB0601,
              location,
              "the artifact contains "
                  + name
                  + " with access flags wider than the compiler output");
        } else if (main
            && original != null
            && !isModuleDescriptor(name)
            && !Arrays.equals(original, bytes)) {
          diagnostics.report(
              RuleId.GB0601,
              location,
              "the main artifact must contain the compiler output unchanged, but "
                  + name
                  + " differs");
        }
      }
    } catch (IOException e) {
      throw new UncheckedIOException("Cannot read the artifact " + artifact, e);
    }
  }

  /**
   * Tells whether a file is a zip-based archive (jar, war, ear, zip). Other attached files, such as
   * the consumer POM of Maven 4, are not checked.
   *
   * @param file the file
   * @return {@code true} if the file starts with a zip local-file or end-of-directory header
   */
  public static boolean isArchive(Path file) {
    if (!Files.isRegularFile(file)) {
      return false;
    }
    try (InputStream in = Files.newInputStream(file)) {
      byte[] header = in.readNBytes(4);
      return header.length == 4
          && header[0] == 'P'
          && header[1] == 'K'
          && ((header[2] == 3 && header[3] == 4) || (header[2] == 5 && header[3] == 6));
    } catch (IOException e) {
      throw new UncheckedIOException("Cannot read " + file, e);
    }
  }

  /**
   * Packaging tools legitimately rewrite module descriptors (for example {@code maven-jar-plugin}
   * adds the {@code ModulePackages} attribute). GlassBox never changes them, so they are excluded
   * from the byte-identity check of the main artifact.
   */
  private static boolean isModuleDescriptor(String classPath) {
    return classPath.equals("module-info.class") || classPath.endsWith("/module-info.class");
  }

  private static String classPath(String entryName) {
    for (String root : CLASS_ROOTS) {
      if (entryName.startsWith(root)) {
        return entryName.substring(root.length());
      }
    }
    return entryName;
  }

  private static Map<String, byte[]> classes(Path dir) {
    Map<String, byte[]> result = new TreeMap<>();
    if (!Files.isDirectory(dir)) {
      return result;
    }
    try (Stream<Path> stream = Files.walk(dir)) {
      for (Path file : stream.filter(Files::isRegularFile).toList()) {
        String relative = dir.relativize(file).toString().replace('\\', '/');
        if (relative.endsWith(".class")) {
          result.put(relative, Files.readAllBytes(file));
        }
      }
    } catch (IOException e) {
      throw new UncheckedIOException("Cannot read " + dir, e);
    }
    return result;
  }
}
