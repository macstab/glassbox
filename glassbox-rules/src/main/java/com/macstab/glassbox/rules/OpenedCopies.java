/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.rules;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import java.util.zip.ZipFile;

import org.jspecify.annotations.Nullable;

import com.macstab.glassbox.rules.SourceFingerprint.CachedHash;
import com.macstab.glassbox.rules.SourceFingerprint.Fingerprint;
import com.macstab.glassbox.rules.SourceFingerprint.Marker;

/**
 * The opened copies of the last Gradle or Maven build, for a test run an IDE starts with its own
 * runner: the opened main classes go in front of the classpath, the {@code @GlassBoxFor} copies of
 * libraries replace their originals. A run on copies older than the code would test old code, so a
 * missing or stale copy is not used: the message says how to build it, and the run starts without
 * them.
 *
 * <p>Stale means: {@link SourceFingerprint#of} over the main source roots the build recorded in its
 * marker, and the policy and project version that decided what to open, no longer matches the
 * fingerprint recorded there. A marker from before this check existed (location only, no
 * fingerprint) is always stale, with a message to rebuild once.
 *
 * <p>The library copies have a decision of their own, independent of the main one: they depend on
 * the test sources (any test file can gain a {@code @GlassBoxFor}), the library artifacts they were
 * copied from and the policy, none of which the main fingerprint covers. The library step records
 * them as a {@link LibraryFingerprint} next to the copies; a copy is swapped in only if that record
 * matches the files now. A record that does not match, is missing or is in an older format keeps
 * the original libraries and sets {@link Result#warning()}; the opened main classes stay in front.
 *
 * <p>A test run must never start against stale code, but it must also never be blocked: on a
 * missing or stale copy the run starts on the classpath the IDE computed, and {@link
 * Result#warning()} carries the message a plugin shows instead. The same for a failure to even
 * decide that (a source tree that changes while walked, a build directory on another drive): the
 * classpath stays as it is, with a short reason in the warning.
 */
public final class OpenedCopies {

  /** The opened main classes of the Gradle plugin, relative to the project directory. */
  static final String GRADLE_CLASSES = "build/glassbox/classes/main";

  /** The opened main classes of the Maven plugin, relative to the project directory. */
  static final String MAVEN_CLASSES = "target/glassbox-classes";

  /**
   * Original and copy of each library the {@code test} suite opens, one tab-separated pair a line.
   */
  static final String GRADLE_LIBRARIES = "build/glassbox/libraries/test.replaced";

  /** The library copies of the Maven plugin, {@code <position>/<name of the original>}. */
  static final String MAVEN_LIBRARIES = "target/glassbox/libraries/entries";

  /**
   * The marker the transform step writes next to {@code policy.json}, below the project's build
   * directory, whatever its name: the opened main classes, relative to the project directory where
   * that is possible, else absolute, then {@link SourceFingerprint#write its fingerprint}. The
   * source of truth for a custom Gradle build directory, Maven {@code project.build.directory} or
   * {@code glassbox.openedClasses}, which the fixed {@link #GRADLE_CLASSES} and {@link
   * #MAVEN_CLASSES} paths miss.
   */
  static final String LOCATION_FILE = "glassbox/opened-classes.location";

  private static final List<String> BUILD_FILES =
      List.of("build.gradle.kts", "build.gradle", "pom.xml");

  /**
   * How many files' hashes {@link #HASH_CACHE} keeps: an IDE session that keeps testing a large
   * project must not grow it without bound; the least recently used entry is dropped first. An
   * entry (the absolute path, the size, two timestamps and a hex-encoded SHA-256) is about 350
   * bytes: measured on JDK 21 with paths of about 100 characters, 200,000 entries held 67 MB, and
   * longer paths cost proportionally more. An IDE process keeps gigabytes for its own indexes; a
   * smaller bound would rehash a large module's whole main source set on every launch, which is the
   * cost this cache exists to avoid.
   */
  private static final int MAX_HASHES = 200_000;

  /**
   * A file's hash, by its absolute path, from the last time this process fingerprinted it: a test
   * launch recomputes the current fingerprint on every run, and a source tree of thousands of files
   * would otherwise be rehashed from scratch every time.
   */
  private static final Map<Path, CachedHash> HASH_CACHE = LruMaps.bounded(MAX_HASHES);

  private static final List<String> ANNOTATIONS =
      List.of("com/macstab/glassbox/GlassBox.class", "com/macstab/glassbox/api/GlassBoxFor.class");

  /**
   * Whether a jar holds GlassBox's annotations, by its path, for the size and time it was asked at:
   * every test launch asks about every jar of the classpath, and a jar is opened once.
   */
  private static final Map<Path, JarAnswer> JAR_ANSWERS = LruMaps.bounded(MAX_HASHES);

  private OpenedCopies() {}

  /**
   * The classpath of a test run, and the warning to show instead of blocking it.
   *
   * @param classpath the classpath unchanged without GlassBox on it or on a missing or stale copy,
   *     else the opened classes first and the library copies in place of their originals
   * @param warning the GlassBox message for a missing or stale copy, {@code null} otherwise
   */
  public record Result(List<Path> classpath, @Nullable String warning) {}

  /**
   * The classpath of a test run with the opened copies of the last build.
   *
   * @param projectDir the Gradle or Maven project the tests belong to
   * @param classpath the classpath the IDE computed for the run
   * @return the patched classpath, or the classpath unchanged with a warning if the opened classes
   *     are missing or older than the code: the run must start without them rather than not at all
   */
  public static Result testClasspath(Path projectDir, List<Path> classpath) {
    return testClasspath(projectDir, classpath, usesGlassBox(classpath));
  }

  /**
   * The classpath of a test run with the opened copies of the last build, for a caller that knows
   * the project uses GlassBox although the run's classpath does not show it, as with a {@code
   * compileOnly} annotation.
   *
   * @param projectDir the Gradle or Maven project the tests belong to
   * @param classpath the classpath the IDE computed for the run
   * @param usesGlassBox whether the project uses GlassBox; {@code false} leaves the classpath
   *     unchanged
   * @return the patched classpath, or the classpath unchanged with a warning if the opened classes
   *     are missing or older than the code
   */
  public static Result testClasspath(Path projectDir, List<Path> classpath, boolean usesGlassBox) {
    if (!usesGlassBox) {
      return new Result(classpath, null);
    }
    try {
      return decide(projectDir, classpath);
    } catch (RuntimeException e) {
      // A directory walk or a build directory on another drive can fail in ways neither of them
      // declares (Files.walk throws mid-stream, not at the call that opens it; Path.relativize
      // across roots throws unchecked): the run must start regardless, on the classpath as is.
      return new Result(classpath, "GlassBox: could not check the opened classes: " + reason(e));
    }
  }

  private static Result decide(Path projectDir, List<Path> classpath) {
    boolean maven = isMaven(projectDir);
    Opened opened = opened(projectDir);
    if (opened == null || oldestFile(opened.classes()) < 0) {
      return new Result(
          classpath,
          "GlassBox: the opened classes of "
              + projectDir
              + " are missing. Build them once with "
              + (maven ? "Maven (`mvn process-classes`)" : "Gradle (`./gradlew glassboxClasses`)")
              + " or run the tests through "
              + (maven ? "Maven." : "Gradle."));
    }
    if (opened.recorded() == null) {
      return new Result(
          classpath,
          "GlassBox: the opened classes of "
              + projectDir
              + " were built by a GlassBox version without a fingerprint, so staleness cannot be"
              + " checked. Rebuild them once with "
              + (maven
                  ? "Maven (`mvn process-classes`)"
                  : "Gradle (`./gradlew glassboxClasses --rerun`)")
              + " or run the tests through "
              + (maven ? "Maven." : "Gradle."));
    }
    Optional<String> reason = stale(projectDir, opened);
    if (reason.isPresent()) {
      return new Result(
          classpath,
          "GlassBox: the opened classes of "
              + projectDir
              + " are older than your code ("
              + reason.get()
              + "). Rebuild them with "
              + (maven
                  ? "Maven (`mvn process-classes`)"
                  : "Gradle (`./gradlew glassboxClasses --rerun`)")
              + " or run the tests through "
              + (maven ? "Maven." : "Gradle."));
    }
    Libraries libraries = libraries(projectDir, opened.workDir(), maven);
    Path recordFile = libraries.directory().resolve(LibraryFingerprint.FILE_NAME);
    String recordText = Files.isRegularFile(recordFile) ? read(recordFile) : null;
    LibraryFingerprint record = recordText == null ? null : LibraryFingerprint.read(recordText);
    String libraryWarning =
        libraryWarning(
            projectDir, opened, libraries.exist() || recordText != null, record, maven, classpath);
    // Without a warning, a record exists whenever there are copies: nothing to swap otherwise.
    Map<Path, Path> copies = Map.of();
    if (libraryWarning == null && record != null) {
      copies = libraries.resolve(classpath, record.originals(projectDir));
      if (maven) {
        libraryWarning = unreceivedWarning(projectDir, libraries.unreceived(copies));
      }
    }
    List<Path> result = new ArrayList<>();
    result.add(opened.classes());
    for (Path entry : classpath) {
      if (!entry.equals(opened.classes())) {
        result.add(copies.getOrDefault(entry, entry));
      }
    }
    return new Result(List.copyOf(result), libraryWarning);
  }

  /**
   * Why the library copies must not be used, as a message, {@code null} if they may be: nothing was
   * copied and nothing recorded, or the {@link LibraryFingerprint} the library step wrote matches
   * the test sources, the originals and the policy now.
   *
   * @param written whether there are copies or a record at all
   * @param recorded the record, {@code null} if there is none or it is in an older format
   */
  private static @Nullable String libraryWarning(
      Path projectDir,
      Opened opened,
      boolean written,
      @Nullable LibraryFingerprint recorded,
      boolean maven,
      List<Path> classpath) {
    if (!written) {
      return null;
    }
    String prefix = "GlassBox: the library copies of " + projectDir;
    String rebuild =
        (maven ? "Maven (`mvn process-classes`)" : "Gradle (`./gradlew glassboxLibrariesTest`)")
            + " or run the tests through "
            + (maven ? "Maven." : "Gradle.");
    if (recorded == null) {
      return prefix
          + " were built without a record of the test sources and libraries they come from, so"
          + " they are not used. Rebuild them with "
          + rebuild;
    }
    byte[] policy = SourceFingerprint.policyBytes(opened.workDir().resolve("policy.json"));
    return recorded
        .staleReason(projectDir, opened.workDir().getParent(), policy, classpath, HASH_CACHE)
        .map(reason ->
            prefix
                + " are older than your test code or dependencies ("
                + reason
                + "), so they are not used. Rebuild them with "
                + rebuild)
        .orElse(null);
  }

  /**
   * The warning for Maven copies no classpath entry received, {@code null} if there are none: the
   * test run must not start silently against an original whose copy the tests were compiled
   * against.
   */
  private static @Nullable String unreceivedWarning(Path projectDir, List<Path> unreceived) {
    if (unreceived.isEmpty()) {
      return null;
    }
    return "GlassBox: the library copies of "
        + projectDir
        + " could not all be matched to the classpath of this run, so the original library is used"
        + " in place of "
        + unreceived.stream().map(Path::toString).sorted().collect(Collectors.joining(", "))
        + " (its original's file name is not unique, or the original is not on the classpath)."
        + " Run the tests through Maven.";
  }

  private static String read(Path file) {
    try {
      return Files.readString(file, StandardCharsets.UTF_8);
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }

  /** The message of a failure to decide: the cause of an {@link UncheckedIOException}, else it. */
  static String reason(RuntimeException e) {
    Throwable cause = e instanceof UncheckedIOException unchecked ? unchecked.getCause() : e;
    String message = cause.getMessage();
    return message != null ? message : cause.getClass().getSimpleName();
  }

  /**
   * Whether the opened classes are stale: the fingerprint of the code now, over the roots {@code
   * opened}'s marker recorded and the policy and project version that built it ({@link
   * SourceFingerprint#policyBytes(Path, Path)}), no longer matches the fingerprint recorded there.
   *
   * @param projectDir the project directory, fingerprint paths are relative to it
   * @param opened the opened classes, with a recorded fingerprint
   * @return the reason, naming the file responsible where that is possible, empty if fresh
   */
  private static Optional<String> stale(Path projectDir, Opened opened) {
    Fingerprint recorded = opened.recorded();
    List<Path> roots = recorded.roots().stream().map(projectDir::resolve).toList();
    byte[] policy =
        SourceFingerprint.policyBytes(
            opened.workDir().resolve("policy.json"),
            opened.workDir().resolve(PolicyFiles.VERSION_FILE));
    Path buildDir = opened.workDir().getParent();
    Fingerprint current = SourceFingerprint.of(projectDir, buildDir, roots, policy, HASH_CACHE);
    return SourceFingerprint.staleReason(recorded, current);
  }

  /**
   * Whether GlassBox's annotations are on a classpath: {@code GlassBox} (glassbox-annotation) or
   * {@code GlassBoxFor} (glassbox-api) in any jar or class directory, whatever it is named. A
   * project with only the api, the documented setup for {@code @GlassBoxFor}, uses GlassBox too.
   *
   * @param classpath the entries
   * @return {@code true} for a project that uses GlassBox
   */
  public static boolean usesGlassBox(List<Path> classpath) {
    for (Path entry : classpath) {
      String name = String.valueOf(entry.getFileName());
      if ((name.startsWith("glassbox-annotation") && name.endsWith(".jar"))
          || holdsAnnotation(entry)) {
        return true;
      }
    }
    return false;
  }

  private static boolean holdsAnnotation(Path entry) {
    if (Files.isDirectory(entry)) {
      return ANNOTATIONS.stream().anyMatch(type -> Files.isRegularFile(entry.resolve(type)));
    }
    try {
      BasicFileAttributes attributes = Files.readAttributes(entry, BasicFileAttributes.class);
      if (!attributes.isRegularFile()) {
        return false;
      }
      JarState state = new JarState(attributes.size(), attributes.lastModifiedTime().toMillis());
      JarAnswer known = JAR_ANSWERS.get(entry);
      if (known != null && known.state().equals(state)) {
        return known.uses();
      }
      boolean uses = jarHoldsAnnotation(entry);
      JAR_ANSWERS.put(entry, new JarAnswer(state, uses));
      return uses;
    } catch (IOException e) {
      return false;
    }
  }

  private static boolean jarHoldsAnnotation(Path jar) {
    try (ZipFile zip = new ZipFile(jar.toFile())) {
      return ANNOTATIONS.stream().anyMatch(type -> zip.getEntry(type) != null);
    } catch (IOException e) {
      // Not a jar (a stub, a half-written file): it holds nothing of GlassBox's.
      return false;
    }
  }

  private record JarState(long size, long modified) {}

  private record JarAnswer(JarState state, boolean uses) {}

  /**
   * The Gradle or Maven project of a file: the nearest directory, from the file upwards, that a
   * GlassBox build wrote its opened classes to or that has a build file. A subproject configured
   * from the root build has no build file of its own, but its opened classes mark it, so the root
   * does not win over it.
   *
   * @param start a file or directory of the project
   * @return the project directory, or {@code null} outside one
   */
  public static @Nullable Path projectDir(Path start) {
    for (Path dir = start.toAbsolutePath(); dir != null; dir = dir.getParent()) {
      if (hasOpenedOutput(dir)) {
        return dir;
      }
      for (String file : BUILD_FILES) {
        if (Files.isRegularFile(dir.resolve(file))) {
          return dir;
        }
      }
    }
    return null;
  }

  /**
   * Whether a build wrote opened classes for this directory: the default Gradle or Maven location,
   * or a {@link #LOCATION_FILE} marker below a direct subdirectory (a custom build directory).
   */
  private static boolean hasOpenedOutput(Path dir) {
    if (Files.isDirectory(dir.resolve(GRADLE_CLASSES))
        || Files.isDirectory(dir.resolve(MAVEN_CLASSES))) {
      return true;
    }
    try (Stream<Path> children = Files.list(dir)) {
      return children.anyMatch(child -> Files.isRegularFile(child.resolve(LOCATION_FILE)));
    } catch (IOException | UncheckedIOException e) {
      return false; // the listing fails lazily when the directory changes or vanishes meanwhile
    }
  }

  private static boolean isMaven(Path projectDir) {
    return Files.isRegularFile(projectDir.resolve("pom.xml"))
        && !Files.isRegularFile(projectDir.resolve("build.gradle.kts"))
        && !Files.isRegularFile(projectDir.resolve("build.gradle"));
  }

  /**
   * The opened classes directory of a build, the work directory (where {@code policy.json}, the
   * marker and the library copies live) it belongs to, and the fingerprint its marker recorded;
   * {@code null} without a fingerprint (a marker from before this check existed, or no marker at
   * all).
   */
  private record Opened(Path classes, Path workDir, @Nullable Fingerprint recorded) {}

  /**
   * The opened directory of either build; the newer one if both exist. Prefers the directory a
   * {@link #LOCATION_FILE} marker names, so a custom build directory or Maven {@code
   * glassbox.openedClasses} is found too; falls back to the fixed default paths, without a
   * fingerprint, for a build from before the marker existed.
   */
  private static @Nullable Opened opened(Path projectDir) {
    Opened located = locate(projectDir);
    if (located != null) {
      return located;
    }
    Path gradle = projectDir.resolve(GRADLE_CLASSES);
    Path maven = projectDir.resolve(MAVEN_CLASSES);
    if (!Files.isDirectory(maven)) {
      return Files.isDirectory(gradle)
          ? new Opened(gradle, projectDir.resolve(GlassBoxWorkDir.GRADLE_DEFAULT), null)
          : null;
    }
    if (!Files.isDirectory(gradle)) {
      return new Opened(maven, projectDir.resolve(GlassBoxWorkDir.MAVEN_DEFAULT), null);
    }
    return oldestFile(maven) > oldestFile(gradle)
        ? new Opened(maven, projectDir.resolve(GlassBoxWorkDir.MAVEN_DEFAULT), null)
        : new Opened(gradle, projectDir.resolve(GlassBoxWorkDir.GRADLE_DEFAULT), null);
  }

  /**
   * The opened classes directory a {@link #LOCATION_FILE} marker names, below a direct subdirectory
   * of the project (the build directory, whatever its name), that subdirectory's own {@code
   * glassbox} work directory, and the marker's fingerprint; the newer build if more than one wrote
   * a marker.
   */
  private static @Nullable Opened locate(Path projectDir) {
    Opened newest = null;
    try (Stream<Path> children = Files.list(projectDir)) {
      for (Path child : children.toList()) {
        Path markerFile = child.resolve(LOCATION_FILE);
        if (!Files.isRegularFile(markerFile)) {
          continue;
        }
        Marker marker = marker(markerFile);
        Path location = marker == null ? null : resolve(projectDir, marker.location());
        if (location != null
            && Files.isDirectory(location)
            && (newest == null || oldestFile(location) > oldestFile(newest.classes()))) {
          newest = new Opened(location, markerFile.getParent(), marker.fingerprint());
        }
      }
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
    return newest;
  }

  /** A location marker's content, {@code null} if it cannot be read or is blank. */
  private static @Nullable Marker marker(Path markerFile) {
    try {
      String text = Files.readString(markerFile, StandardCharsets.UTF_8);
      return text.isBlank() ? null : SourceFingerprint.read(text);
    } catch (IOException e) {
      return null;
    }
  }

  /**
   * A marker's location line resolved against the project directory, {@code null} if blank. The
   * build writes it relative to the project directory where that is possible, so the build cache
   * stays relocatable; absolute for a build directory outside the project.
   */
  private static @Nullable Path resolve(Path projectDir, String location) {
    if (location.isEmpty()) {
      return null;
    }
    Path path = Path.of(location);
    return path.isAbsolute() ? path : projectDir.resolve(path);
  }

  /** The modification time of the oldest file below a directory, {@code -1} without files. */
  private static long oldestFile(Path dir) {
    try (Stream<Path> files = Files.walk(dir)) {
      return files.filter(Files::isRegularFile).mapToLong(OpenedCopies::modified).min().orElse(-1);
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }

  /** The modification time, {@link Long#MAX_VALUE} (never the oldest) for a file that vanished. */
  static long modified(Path path) {
    try {
      return Files.getLastModifiedTime(path).toMillis();
    } catch (IOException e) {
      return Long.MAX_VALUE;
    }
  }

  /**
   * The library copies, as the library step left them: Gradle lists original and copy; Maven keeps
   * only the copies, under the original's file name.
   *
   * @param directory the directory that holds them and their {@link LibraryFingerprint}
   * @param byPath the copy of each listed original (Gradle)
   * @param byName the copies by the file name of their original
   */
  private record Libraries(Path directory, Map<Path, Path> byPath, Map<Path, List<Path>> byName) {

    boolean exist() {
      return !byName.isEmpty();
    }

    /**
     * The copies by the classpath entry they replace. An entry is replaced if it is the original of
     * a copy: listed with it (Gradle), or the one recorded original of the copy's file name (Maven,
     * whose copies carry only that name). Otherwise an entry is replaced if exactly one copy has
     * its file name and no other entry does (the IDE may resolve the same library at another path).
     *
     * @param classpath the classpath of the run
     * @param originals the originals the {@link LibraryFingerprint} recorded, absolute
     */
    Map<Path, Path> resolve(List<Path> classpath, List<Path> originals) {
      Map<Path, Path> byOriginal = new HashMap<>(byPath);
      Map<Path, List<Path>> originalsByName =
          originals.stream().collect(Collectors.groupingBy(Path::getFileName));
      originalsByName.forEach((name, sameName) -> {
        Path copy = only(byName.get(name));
        if (copy != null && sameName.size() == 1) {
          byOriginal.putIfAbsent(sameName.get(0), copy);
        }
      });
      Map<Path, Integer> names = new HashMap<>();
      for (Path entry : classpath) {
        names.merge(entry.getFileName(), 1, Integer::sum);
      }
      Map<Path, Path> result = new HashMap<>();
      for (Path entry : classpath) {
        Path copy = byOriginal.get(entry.toAbsolutePath().normalize());
        if (copy == null && names.get(entry.getFileName()) == 1) {
          copy = only(byName.get(entry.getFileName()));
        }
        if (copy != null && Files.exists(copy)) {
          result.put(entry, copy);
        }
      }
      return result;
    }

    /**
     * The copies no entry of {@code copies} received, sorted; for Maven, whose copies are listed
     * from disk, so every one exists.
     */
    List<Path> unreceived(Map<Path, Path> copies) {
      return byName.values().stream()
          .flatMap(List::stream)
          .filter(copy -> !copies.containsValue(copy))
          .sorted()
          .toList();
    }

    private static @Nullable Path only(@Nullable List<Path> copies) {
      return copies != null && copies.size() == 1 ? copies.get(0) : null;
    }
  }

  /**
   * Reads the library copies from {@code workDir}, the work directory the opened classes came from,
   * so a custom build directory is found too; falls back to the fixed {@link #GRADLE_LIBRARIES} /
   * {@link #MAVEN_LIBRARIES} paths if that work directory has none.
   */
  private static Libraries libraries(Path projectDir, Path workDir, boolean maven) {
    Map<Path, Path> byPath = new HashMap<>();
    Map<Path, List<Path>> byName = new HashMap<>();
    Path directory = workDir.resolve("libraries");
    try {
      if (maven) {
        Path entries = directory.resolve("entries");
        if (!Files.isDirectory(entries)) {
          entries = projectDir.resolve(MAVEN_LIBRARIES);
          directory = entries.getParent();
        }
        if (Files.isDirectory(entries)) {
          try (Stream<Path> positions = Files.list(entries)) {
            for (Path position : positions.toList()) {
              try (Stream<Path> copies = Files.list(position)) {
                copies.forEach(copy -> add(byName, copy.getFileName(), copy));
              }
            }
          }
        }
      } else {
        Path list = directory.resolve("test.replaced");
        if (!Files.isRegularFile(list)) {
          list = projectDir.resolve(GRADLE_LIBRARIES);
          directory = list.getParent();
        }
        if (Files.isRegularFile(list)) {
          for (String line : Files.readAllLines(list, StandardCharsets.UTF_8)) {
            int tab = line.indexOf('\t');
            if (tab > 0) {
              Path original = Path.of(line.substring(0, tab));
              Path copy = Path.of(line.substring(tab + 1));
              byPath.put(original.toAbsolutePath().normalize(), copy);
              add(byName, original.getFileName(), copy);
            }
          }
        }
      }
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
    return new Libraries(directory, byPath, byName);
  }

  private static void add(Map<Path, List<Path>> byName, Path name, Path copy) {
    byName.computeIfAbsent(name, key -> new ArrayList<>()).add(copy);
  }
}
