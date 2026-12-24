/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.rules;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Stream;

import org.jspecify.annotations.Nullable;

import com.macstab.glassbox.rules.SourceFingerprint.CachedHash;
import com.macstab.glassbox.rules.SourceFingerprint.Entry;
import com.macstab.glassbox.rules.SourceFingerprint.Fingerprint;

/**
 * Whether the {@code @GlassBoxFor} library copies of a build still match what they were made from:
 * the test sources that were scanned for declarations (any test file can gain one), the original
 * library artifacts that were copied, and the policy. {@link SourceFingerprint} covers the main
 * sources only, so the library copies need their own record, written by the library step next to
 * the copies ({@link #FILE_NAME} beside the Gradle {@code test.replaced} list or the Maven {@code
 * entries} directory) and verified by {@link OpenedCopies} before it swaps a copy in.
 *
 * <p>The text is {@link SourceFingerprint}'s marker format (location line {@code library-copies},
 * {@code format=4}, roots, policy, one {@code file=} line per test source) followed by one {@code
 * artifact=} line per original (path, size, SHA-256, tab separated) and one {@code declares=} line
 * per test file that declares {@code @GlassBoxFor}: the test sources reuse the writer, the reader
 * and the hash cache and racy-timestamp rule of the main fingerprint. A file in another format, one
 * without the {@value #LIBRARY_FORMAT} line (written before the declaring files were recorded), or
 * none, reads as {@code null}: never fresh.
 *
 * <p>Only a change that can alter what the copies hold makes them stale: a recorded declaring file
 * that changed or is gone, a changed or new test file that now declares {@code @GlassBoxFor}
 * ({@link GlassBoxForText}), the originals, the policy. Any other test edit leaves them fresh, so a
 * project without any declaration is never warned.
 *
 * @param sources the test sources below the scanned roots, with the policy digest
 * @param artifacts the originals the copies were made from, a class directory by a digest over its
 *     files
 * @param declaring the test files that declare {@code @GlassBoxFor}, relative to the project
 *     directory as in {@code sources}, sorted
 */
public record LibraryFingerprint(
    Fingerprint sources, List<Entry> artifacts, List<String> declaring) {

  /** The file name of the record, in the directory that holds the library copies. */
  public static final String FILE_NAME = "test.fingerprint";

  private static final String LOCATION = "library-copies";
  private static final String ARTIFACT = "artifact=";
  private static final String DECLARES = "declares=";
  private static final String LIBRARY_FORMAT = "library-format=2";

  /**
   * The test sources the declarations were scanned from, hashed now. Call it before the scan reads
   * them: a save after this point shows up as stale, never as fresh.
   *
   * @param projectDir the project directory, paths are relative to it
   * @param buildDir the build's own output directory, a root below it is generated and skipped
   * @param roots the test source roots that are scanned
   * @return the Java files below the roots, no policy
   */
  public static Fingerprint testSources(Path projectDir, Path buildDir, List<Path> roots) {
    return testSources(projectDir, buildDir, roots, new HashMap<>());
  }

  static Fingerprint testSources(
      Path projectDir, Path buildDir, List<Path> roots, Map<Path, CachedHash> cache) {
    return SourceFingerprint.of(
        projectDir,
        buildDir,
        roots,
        new byte[0],
        cache,
        file -> String.valueOf(file.getFileName()).endsWith(".java"));
  }

  /**
   * The record of a library step.
   *
   * @param projectDir the project directory, artifact paths are relative to it where possible
   * @param testSources the snapshot {@link #testSources} took before the scan
   * @param policy the policy file content that decided what to open
   * @param originals the original library entries the copies were made from
   * @param declarations the declarations the scan found, whose files are recorded as declaring
   * @return the record
   */
  public static LibraryFingerprint of(
      Path projectDir,
      Fingerprint testSources,
      byte[] policy,
      List<Path> originals,
      List<Declaration> declarations) {
    Map<Path, CachedHash> cache = new HashMap<>();
    List<Entry> artifacts = new ArrayList<>();
    for (Path original : originals) {
      artifact(projectDir, original, cache).ifPresent(artifacts::add);
    }
    artifacts.sort(Comparator.comparing(Entry::path));
    // A declaration names its file relative to a source root: the recorded files are the ones of
    // the snapshot that this root and name resolve to (a name present in two roots counts for
    // both, which can only warn more).
    List<String> declaring =
        testSources.entries().stream()
            .map(Entry::path)
            .filter(path ->
                declarations.stream()
                    .anyMatch(d ->
                        testSources.roots().stream()
                            .anyMatch(root -> path.equals(join(root, d.source())))))
            .sorted()
            .toList();
    return new LibraryFingerprint(
        new Fingerprint(
            testSources.roots(), testSources.entries(), SourceFingerprint.digest(policy)),
        List.copyOf(artifacts),
        declaring);
  }

  private static String join(String root, String source) {
    return root.isEmpty() ? source : root + "/" + source;
  }

  /**
   * The text to store.
   *
   * @return the record in the marker format
   */
  public String write() {
    StringBuilder text = new StringBuilder(SourceFingerprint.write(LOCATION, sources));
    text.append(LIBRARY_FORMAT).append('\n');
    for (String path : declaring) {
      text.append(DECLARES).append(SourceFingerprint.escape(path)).append('\n');
    }
    for (Entry artifact : artifacts) {
      text.append(ARTIFACT)
          .append(SourceFingerprint.escape(artifact.path()))
          .append('\t')
          .append(artifact.size())
          .append('\t')
          .append(artifact.hash())
          .append('\n');
    }
    return text.toString();
  }

  /**
   * Parses a stored record.
   *
   * @param text the file's content
   * @return the record, {@code null} if it is blank, not in the current format or damaged
   */
  public static @Nullable LibraryFingerprint read(String text) {
    if (text.isBlank()) {
      return null;
    }
    Fingerprint sources = SourceFingerprint.read(text).fingerprint();
    if (sources == null || text.lines().noneMatch(LIBRARY_FORMAT::equals)) {
      return null;
    }
    List<Entry> artifacts = new ArrayList<>();
    List<String> declaring = new ArrayList<>();
    for (String line : text.lines().toList()) {
      if (line.startsWith(DECLARES)) {
        declaring.add(
            SourceFingerprint.normalize(
                SourceFingerprint.unescape(line.substring(DECLARES.length()))));
      } else if (line.startsWith(ARTIFACT)) {
        String[] fields = line.substring(ARTIFACT.length()).split("\t");
        if (fields.length == 3) {
          long size;
          try {
            size = Long.parseLong(fields[1]);
          } catch (NumberFormatException e) {
            // A damaged record is a missing one: never fresh, and no failure to decide that
            // would take the main opened classes' own check down with it.
            return null;
          }
          artifacts.add(
              new Entry(
                  SourceFingerprint.normalize(SourceFingerprint.unescape(fields[0])),
                  size,
                  fields[2]));
        }
      }
    }
    artifacts.sort(Comparator.comparing(Entry::path));
    declaring.sort(Comparator.naturalOrder());
    return new LibraryFingerprint(sources, List.copyOf(artifacts), List.copyOf(declaring));
  }

  /**
   * The originals the copies were made from.
   *
   * @param projectDir the project directory the recorded paths are relative to
   * @return their absolute, normalized paths, in the recorded order
   */
  List<Path> originals(Path projectDir) {
    return artifacts.stream().map(artifact -> resolve(projectDir, artifact.path())).toList();
  }

  /**
   * Why the library copies no longer match, naming the file responsible.
   *
   * @param projectDir the project directory
   * @param buildDir the build's output directory, as at the library step
   * @param policy the policy file content now
   * @param classpath the classpath of the run that wants to use the copies
   * @param cache the hashes computed before, updated in place
   * @return the reason, empty if the copies are fresh
   */
  Optional<String> staleReason(
      Path projectDir,
      Path buildDir,
      byte[] policy,
      List<Path> classpath,
      Map<Path, CachedHash> cache) {
    List<Path> roots = sources.roots().stream().map(projectDir::resolve).toList();
    Fingerprint now = testSources(projectDir, buildDir, roots, cache);
    // Without declarations and copies the policy decides nothing: there is nothing to be stale.
    if ((!declaring.isEmpty() || !artifacts.isEmpty())
        && !sources.policyDigest().equals(SourceFingerprint.digest(policy))) {
      return Optional.of("the GlassBox configuration changed since the last build");
    }
    Optional<String> changed = declarationReason(projectDir, now);
    if (changed.isPresent()) {
      return changed;
    }
    for (Entry recorded : artifacts) {
      Optional<Entry> current = artifact(projectDir, resolve(projectDir, recorded.path()), cache);
      if (current.isEmpty()) {
        return Optional.of(recorded.path() + " was removed since the last build");
      }
      if (current.get().size() != recorded.size()
          || !current.get().hash().equals(recorded.hash())) {
        return Optional.of(recorded.path() + " changed since the last build");
      }
    }
    // A library is recorded once per form the build saw it in (a project dependency as class
    // directory and as jar, an IDE runs with one of them), so one missing is no sign of change:
    // none present is, the classpath then holds other versions or other libraries. An entry is
    // present if it is a recorded original or, as the IDE may resolve a library elsewhere, has
    // the file name and the content of one. Another file of that name is what the copy would
    // replace by name (OpenedCopies swaps a name that is unique on the classpath): a newer
    // snapshot in a new folder must not be replaced by the copy of an older one.
    boolean present = false;
    Map<Path, Integer> names = new HashMap<>();
    for (Path entry : classpath) {
      names.merge(entry.getFileName(), 1, Integer::sum);
    }
    for (Path entry : classpath) {
      Path normal = entry.toAbsolutePath().normalize();
      if (artifacts.stream().anyMatch(a -> resolve(projectDir, a.path()).equals(normal))) {
        present = true;
        continue;
      }
      List<Entry> sameName =
          artifacts.stream()
              .filter(a -> sameFileName(resolve(projectDir, a.path()), normal))
              .toList();
      if (sameName.isEmpty() || names.get(entry.getFileName()) != 1) {
        continue;
      }
      Optional<Entry> current = artifact(projectDir, normal, cache);
      if (current.isPresent()
          && sameName.stream()
              .anyMatch(
                  a -> a.size() == current.get().size() && a.hash().equals(current.get().hash()))) {
        present = true;
      } else {
        return Optional.of(
            normal.getFileName()
                + " on the classpath of this run is not the library the copy was made from"
                + " ("
                + sameName.get(0).path()
                + "), a dependency version may have changed");
      }
    }
    if (!artifacts.isEmpty() && !present) {
      return Optional.of(
          artifacts.get(0).path()
              + " is not on the classpath of this run, a dependency version may have changed");
    }
    return Optional.empty();
  }

  /**
   * The first test file whose change can alter the copies: a recorded declaring file that changed
   * or is gone, a changed or new file that declares {@code @GlassBoxFor} now.
   */
  private Optional<String> declarationReason(Path projectDir, Fingerprint now) {
    Map<String, Entry> before = new HashMap<>();
    sources.entries().forEach(entry -> before.put(entry.path(), entry));
    Map<String, Entry> after = new HashMap<>();
    now.entries().forEach(entry -> after.put(entry.path(), entry));
    for (String path : declaring) {
      if (!after.containsKey(path)) {
        return Optional.of(path + " was removed since the last build");
      }
    }
    for (Entry entry : now.entries()) {
      Entry was = before.get(entry.path());
      if (was != null && was.size() == entry.size() && was.hash().equals(entry.hash())) {
        continue;
      }
      if (declaring.contains(entry.path()) || declares(projectDir.resolve(entry.path()))) {
        return Optional.of(
            entry.path() + (was == null ? " was added" : " changed") + " since the last build");
      }
    }
    return Optional.empty();
  }

  /** Whether the file declares {@code @GlassBoxFor}; one that cannot be read may, so it does. */
  private static boolean declares(Path file) {
    try {
      return GlassBoxForText.declares(new String(Files.readAllBytes(file), StandardCharsets.UTF_8));
    } catch (IOException e) {
      return true;
    }
  }

  private static boolean sameFileName(Path original, Path entry) {
    return String.valueOf(entry.getFileName()).equals(String.valueOf(original.getFileName()));
  }

  private static Path resolve(Path projectDir, String path) {
    return projectDir.toAbsolutePath().resolve(path).normalize();
  }

  /**
   * One original: a jar by its size and hash, a class directory by the number of its files and a
   * digest over their relative paths and hashes. Empty if it is gone.
   */
  private static Optional<Entry> artifact(
      Path projectDir, Path original, Map<Path, CachedHash> cache) {
    Path file = original.toAbsolutePath().normalize();
    String path = SourceFingerprint.relative(projectDir.toAbsolutePath(), file);
    if (!Files.isDirectory(file)) {
      return SourceFingerprint.fileEntry(projectDir.toAbsolutePath(), file, cache)
          .map(entry -> new Entry(path, entry.size(), entry.hash()));
    }
    return directory(path, file, cache);
  }

  /** A class directory's entry, recorded as {@code path}; empty if it vanished. */
  static Optional<Entry> directory(String path, Path file, Map<Path, CachedHash> cache) {
    StringBuilder listing = new StringBuilder();
    long count = 0;
    try (Stream<Path> files = Files.walk(file)) {
      for (Path child : files.filter(Files::isRegularFile).sorted().toList()) {
        Optional<Entry> entry = SourceFingerprint.fileEntry(file, child, cache);
        if (entry.isPresent()) {
          count++;
          listing.append(entry.get().path()).append('\t').append(entry.get().hash()).append('\n');
        }
      }
    } catch (IOException e) {
      if (e instanceof NoSuchFileException) {
        return Optional.empty();
      }
      throw new UncheckedIOException(e);
    }
    return Optional.of(
        new Entry(
            path,
            count,
            SourceFingerprint.digest(listing.toString().getBytes(StandardCharsets.UTF_8))));
  }
}
