/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.rules;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.FileVisitOption;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Predicate;
import java.util.stream.Stream;

import org.jspecify.annotations.Nullable;

/**
 * Whether the opened classes of a build still match the code: exactly, not by file timestamps.
 * {@link #of} is the one place that computes a fingerprint of a build's main source roots and its
 * GlassBox configuration, and {@link #write}/{@link #read} the one format that stores it next to
 * {@link OpenedCopies#LOCATION_FILE}; the build plugins call {@link #of} and {@link #write} when
 * they open the classes, {@link OpenedCopies} calls {@link #read} and {@link #staleReason} to
 * decide whether an IDE may use them. Writer and reader can never disagree because they share this
 * code.
 */
public final class SourceFingerprint {

  private static final String FORMAT = "format=4";
  private static final List<String> GENERATED = List.of("build", "target");

  /**
   * Gradle's own default excludes (see {@code DirectoryScanner}'s defaults, shared with Ant), by
   * simple file name, one path segment at a time: {@code glassboxClasses} never sees these as
   * inputs, so fingerprinting them would flag a build stale that a rebuild can never clear.
   */
  private static final List<String> DEFAULT_EXCLUDES =
      List.of(
          "*~",
          "#*#",
          ".#*",
          "%*%",
          "._*",
          "CVS",
          ".cvsignore",
          "SCCS",
          "vssver.scc",
          ".svn",
          ".git",
          ".gitattributes",
          ".gitignore",
          ".gitmodules",
          ".hg",
          ".hgignore",
          ".hgsub",
          ".hgsubstate",
          ".hgtags",
          ".bzr",
          ".bzrignore",
          ".DS_Store");

  private SourceFingerprint() {}

  /**
   * One file below a recorded source root.
   *
   * @param path the file, relative to the project directory
   * @param size the file's size in bytes
   * @param hash the SHA-256 of the file's content, hex-encoded
   */
  public record Entry(String path, long size, String hash) {}

  /**
   * How much older than {@link CachedHash#hashedAt} a file's modification time must be for the
   * cached hash to be trusted: the "racy git" rule. A file saved within this window of when it was
   * hashed could be saved again, by a coarse-timestamp file system or a second save in the same
   * tick, without its modification time changing again; only outside the window is "same size, same
   * mtime" reliable evidence that the content is unchanged too.
   */
  private static final long HASH_CACHE_SAFETY_WINDOW_MILLIS = 2_000;

  /**
   * A file's hash, from the last time {@link #of} computed it, with the size and modification time
   * it saw then: a cheap, usually reliable sign that a file an IDE process already hashed is
   * unchanged, so {@link #hash} can skip reading it again.
   *
   * @param size the file's size when {@code hash} was computed
   * @param modified the file's last-modified time when {@code hash} was computed, in epoch
   *     milliseconds
   * @param hashedAt the wall-clock time {@code hash} was computed, in epoch milliseconds: see
   *     {@link #HASH_CACHE_SAFETY_WINDOW_MILLIS}
   * @param hash the SHA-256 of the file's content, hex-encoded
   */
  record CachedHash(long size, long modified, long hashedAt, String hash) {}

  /**
   * The fingerprint of a build: its main source roots, every file below them, and the GlassBox
   * configuration that decided what to open.
   *
   * @param roots the source roots that were fingerprinted, relative to the project directory,
   *     sorted
   * @param entries every file below {@code roots}, relative to the project directory, sorted by
   *     path
   * @param policyDigest the SHA-256 of the policy file content, hex-encoded
   */
  public record Fingerprint(List<String> roots, List<Entry> entries, String policyDigest) {}

  /**
   * The location and fingerprint a marker holds.
   *
   * @param location {@link OpenedCopies#LOCATION_FILE}'s own content
   * @param fingerprint the fingerprint, {@code null} for a marker written before this format
   *     existed (location only)
   */
  public record Marker(String location, @Nullable Fingerprint fingerprint) {}

  /**
   * The fingerprint of a build, computed now.
   *
   * @param projectDir the project directory, fingerprint paths are relative to it
   * @param sourceRoots the main source roots the build compiled; a root below the project's {@code
   *     build} or {@code target} directory (generated sources) is skipped
   * @param policy the policy file content that decided what to open
   * @return the fingerprint
   */
  public static Fingerprint of(Path projectDir, List<Path> sourceRoots, byte[] policy) {
    return of(projectDir, sourceRoots, policy, new HashMap<>());
  }

  /**
   * The fingerprint of a build with a build directory that is not {@code build} or {@code target}.
   *
   * @param projectDir the project directory, fingerprint paths are relative to it
   * @param buildDir the build's own output directory (Gradle {@code layout.buildDirectory}, Maven
   *     {@code project.build.directory}): a source root below it is generated and skipped, like one
   *     below the {@code build} or {@code target} default
   * @param sourceRoots the main source roots the build compiled
   * @param policy the policy file content that decided what to open
   * @return the fingerprint
   */
  public static Fingerprint of(
      Path projectDir, Path buildDir, List<Path> sourceRoots, byte[] policy) {
    return of(projectDir, buildDir, sourceRoots, policy, new HashMap<>());
  }

  /**
   * The bytes a policy file's digest is computed from: its content if it exists, an empty array
   * otherwise. The one rule a writer that may run before the policy is written (Maven's {@code
   * transform} without {@code policy} bound) and a reader that finds it missing both apply, so they
   * can never disagree about what a missing file digests to.
   *
   * @param policyFile the policy file, may not exist
   * @return the bytes to digest
   */
  public static byte[] policyBytes(Path policyFile) {
    try {
      return Files.isRegularFile(policyFile) ? Files.readAllBytes(policyFile) : new byte[0];
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }

  /**
   * The bytes the opened main classes' policy digest is computed from: {@link #policyBytes} of the
   * policy and, after a zero byte, of the project version file beside it ({@link
   * PolicyFiles#VERSION_FILE}). The version decides with {@code closeExpired} what is opened, so a
   * new version makes the opened classes stale. A missing or empty version file adds nothing: the
   * digest is the policy's alone, as before that file existed. The one rule the writers (the Gradle
   * {@code glassboxFingerprint} task, the Maven {@code fingerprint} and {@code transform} goals)
   * and {@link OpenedCopies} apply.
   *
   * @param policyFile the policy file, may not exist
   * @param versionFile the project version file, may not exist
   * @return the bytes to digest
   */
  public static byte[] policyBytes(Path policyFile, Path versionFile) {
    return policyBytes(policyBytes(policyFile), policyBytes(versionFile));
  }

  /**
   * {@link #policyBytes(Path, Path)} for contents already read.
   *
   * @param policy the bytes of the policy file, empty if it does not exist
   * @param version the bytes of the project version file, empty if it does not exist
   * @return the bytes to digest
   */
  public static byte[] policyBytes(byte[] policy, byte[] version) {
    if (version.length == 0) {
      return policy;
    }
    byte[] both = Arrays.copyOf(policy, policy.length + 1 + version.length);
    System.arraycopy(version, 0, both, policy.length + 1, version.length);
    return both;
  }

  /**
   * The fingerprint of a build, computed now, reusing a hash {@code hashCache} already has for a
   * file whose size and modification time have not changed since. {@link OpenedCopies} is the one
   * caller that keeps its cache across calls, so a long-lived IDE process rehashes only the files
   * that actually changed between test launches; {@link #of(Path, List, byte[])} passes a fresh,
   * one-shot cache and always hashes every file.
   *
   * @param hashCache a file's absolute path to the size, modification time and hash last computed
   *     for it; read and updated in place
   * @return the fingerprint
   */
  static Fingerprint of(
      Path projectDir, List<Path> sourceRoots, byte[] policy, Map<Path, CachedHash> hashCache) {
    return of(projectDir, projectDir.resolve("build"), sourceRoots, policy, hashCache);
  }

  /** As above, for a build directory that may not be one of the defaults. */
  static Fingerprint of(
      Path projectDir,
      Path buildDir,
      List<Path> sourceRoots,
      byte[] policy,
      Map<Path, CachedHash> hashCache) {
    return of(projectDir, buildDir, sourceRoots, policy, hashCache, file -> true);
  }

  /** As above, over the files below the roots that {@code accepted} lets through. */
  static Fingerprint of(
      Path projectDir,
      Path buildDir,
      List<Path> sourceRoots,
      byte[] policy,
      Map<Path, CachedHash> hashCache,
      Predicate<Path> accepted) {
    List<Path> configured = new ArrayList<>();
    List<Path> existing = new ArrayList<>();
    for (Path root : sourceRoots) {
      if (!generated(projectDir, buildDir, root)) {
        configured.add(root);
        if (Files.isDirectory(root)) {
          existing.add(root);
        }
      }
    }
    // Every configured root is recorded, even one that does not exist yet (a language's source
    // root before its first file): OpenedCopies recomputes "current" over exactly these roots, so
    // a root missing here would never be checked once it is created. Only existing roots are
    // walked; a root created later is walked the next time, with nothing recorded for it yet, so
    // its new files show up as additions.
    List<String> roots =
        configured.stream().map(root -> relative(projectDir, root)).sorted().toList();
    List<Entry> entries = new ArrayList<>();
    for (Path root : existing) {
      // Follows links: a source root or folder may be a symlink to shared sources, and the compiler
      // reads through it. A link loop surfaces as an UncheckedIOException
      // (FileSystemLoopException),
      // the same "cannot decide" as any other unreadable tree.
      try (Stream<Path> files = Files.walk(root, FileVisitOption.FOLLOW_LINKS)) {
        for (Path file :
            files
                .filter(Files::isRegularFile)
                .filter(accepted)
                .filter(file -> !excluded(root, file))
                .toList()) {
          fileEntry(projectDir, file, hashCache).ifPresent(entries::add);
        }
      } catch (IOException e) {
        throw new UncheckedIOException(e);
      }
    }
    entries.sort(Comparator.comparing(Entry::path));
    return new Fingerprint(roots, List.copyOf(entries), digest(policy));
  }

  /**
   * One file's entry, or empty if it vanished between being listed by the walk and being processed
   * here: an IDE's safe-write temp file ({@code *___jb_tmp___}), or a plain deletion mid-walk. The
   * next fingerprint sees whatever the file settles on, so skipping it here (rather than failing
   * the whole walk) costs nothing but a one-build delay in noticing its final state.
   */
  static Optional<Entry> fileEntry(Path projectDir, Path file, Map<Path, CachedHash> hashCache) {
    try {
      long size = Files.size(file);
      long modified = Files.getLastModifiedTime(file).toMillis();
      return Optional.of(
          new Entry(relative(projectDir, file), size, hash(file, size, modified, hashCache)));
    } catch (NoSuchFileException e) {
      return Optional.empty();
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }

  /** Whether any path segment between {@code root} and {@code file} matches a default exclude. */
  private static boolean excluded(Path root, Path file) {
    for (Path segment : root.relativize(file)) {
      String name = segment.toString();
      if (DEFAULT_EXCLUDES.stream().anyMatch(pattern -> matchesExclude(pattern, name))) {
        return true;
      }
    }
    return false;
  }

  /** A default exclude pattern against one path segment: at most one {@code *}, anywhere in it. */
  private static boolean matchesExclude(String pattern, String name) {
    int star = pattern.indexOf('*');
    if (star < 0) {
      return name.equals(pattern);
    }
    String prefix = pattern.substring(0, star);
    String suffix = pattern.substring(star + 1);
    return name.length() >= prefix.length() + suffix.length()
        && name.startsWith(prefix)
        && name.endsWith(suffix);
  }

  /**
   * {@code file}'s content hash, from {@code cache} if its size and modification time match and the
   * cached hash is outside the {@link #HASH_CACHE_SAFETY_WINDOW_MILLIS} racy window.
   */
  private static String hash(Path file, long size, long modified, Map<Path, CachedHash> cache)
      throws IOException {
    Path key = file.toAbsolutePath();
    CachedHash cached = cache.get(key);
    if (cached != null
        && cached.size() == size
        && cached.modified() == modified
        && modified < cached.hashedAt() - HASH_CACHE_SAFETY_WINDOW_MILLIS) {
      return cached.hash();
    }
    String fresh = digest(Files.readAllBytes(file));
    cache.put(key, new CachedHash(size, modified, System.currentTimeMillis(), fresh));
    return fresh;
  }

  /**
   * The marker text: the opened classes' location, then the fingerprint.
   *
   * @param location {@link OpenedCopies#LOCATION_FILE}'s own content
   * @param fingerprint the fingerprint of the build that wrote the marker
   * @return the text to write
   */
  public static String write(String location, Fingerprint fingerprint) {
    StringBuilder text = new StringBuilder(location).append('\n').append(FORMAT).append('\n');
    for (String root : fingerprint.roots()) {
      text.append("root=").append(root).append('\n');
    }
    text.append("policy=").append(fingerprint.policyDigest()).append('\n');
    for (Entry entry : fingerprint.entries()) {
      text.append("file=")
          .append(escape(entry.path()))
          .append('\t')
          .append(entry.size())
          .append('\t')
          .append(entry.hash())
          .append('\n');
    }
    return text.toString();
  }

  /**
   * Percent-encodes {@code %}, tab, CR and LF, so a path containing one of them (rare, but valid on
   * most file systems) cannot be mistaken for the {@code file=} line's own field separator or line
   * break; {@link #unescape} reverses it.
   */
  static String escape(String path) {
    if (path.indexOf('%') < 0
        && path.indexOf('\t') < 0
        && path.indexOf('\r') < 0
        && path.indexOf('\n') < 0) {
      return path;
    }
    StringBuilder out = new StringBuilder(path.length());
    for (int i = 0; i < path.length(); i++) {
      char c = path.charAt(i);
      switch (c) {
        case '%' -> out.append("%25");
        case '\t' -> out.append("%09");
        case '\r' -> out.append("%0D");
        case '\n' -> out.append("%0A");
        default -> out.append(c);
      }
    }
    return out.toString();
  }

  static String unescape(String text) {
    if (text.indexOf('%') < 0) {
      return text;
    }
    StringBuilder out = new StringBuilder(text.length());
    for (int i = 0; i < text.length(); i++) {
      char c = text.charAt(i);
      if (c == '%' && i + 2 < text.length()) {
        try {
          out.append((char) Integer.parseInt(text.substring(i + 1, i + 3), 16));
          i += 2;
          continue;
        } catch (NumberFormatException e) {
          // not one of our escapes after all: keep the literal '%'.
        }
      }
      out.append(c);
    }
    return out.toString();
  }

  /**
   * Parses a marker's text.
   *
   * @param text the marker's content, not blank
   * @return the location and, if the marker has one, its fingerprint
   */
  public static Marker read(String text) {
    List<String> lines = text.lines().toList();
    String location = lines.get(0).strip();
    if (lines.size() < 2 || !lines.get(1).equals(FORMAT)) {
      return new Marker(location, null);
    }
    List<String> roots = new ArrayList<>();
    List<Entry> entries = new ArrayList<>();
    String policyDigest = "";
    for (int i = 2; i < lines.size(); i++) {
      String line = lines.get(i);
      if (line.startsWith("root=")) {
        roots.add(normalize(line.substring("root=".length())));
      } else if (line.startsWith("policy=")) {
        policyDigest = line.substring("policy=".length()).strip();
      } else if (line.startsWith("file=")) {
        String[] fields = line.substring("file=".length()).split("\t");
        if (fields.length == 3) {
          try {
            entries.add(
                new Entry(normalize(unescape(fields[0])), Long.parseLong(fields[1]), fields[2]));
          } catch (NumberFormatException e) {
            // A damaged marker counts as one without a fingerprint, like an unknown format.
            return new Marker(location, null);
          }
        }
      }
    }
    roots.sort(Comparator.naturalOrder());
    entries.sort(Comparator.comparing(Entry::path));
    return new Marker(
        location, new Fingerprint(List.copyOf(roots), List.copyOf(entries), policyDigest));
  }

  /**
   * Why {@code recorded} no longer matches {@code current}, naming the one file responsible where
   * that is possible.
   *
   * @param recorded the fingerprint the opened classes were built with
   * @param current the fingerprint of the code now
   * @return the reason, empty if they match
   */
  public static Optional<String> staleReason(Fingerprint recorded, Fingerprint current) {
    if (!recorded.policyDigest().equals(current.policyDigest())) {
      return Optional.of(
          "the GlassBox configuration or the project version changed since the last build");
    }
    List<Entry> before = recorded.entries();
    List<Entry> after = current.entries();
    int i = 0;
    int j = 0;
    while (i < before.size() || j < after.size()) {
      if (i >= before.size()) {
        return Optional.of(after.get(j).path() + " was added since the last build");
      }
      if (j >= after.size()) {
        return Optional.of(before.get(i).path() + " was removed since the last build");
      }
      Entry was = before.get(i);
      Entry is = after.get(j);
      int order = was.path().compareTo(is.path());
      if (order == 0) {
        if (was.size() != is.size() || !was.hash().equals(is.hash())) {
          return Optional.of(is.path() + " changed since the last build");
        }
        i++;
        j++;
      } else if (order < 0) {
        return Optional.of(was.path() + " was removed since the last build");
      } else {
        return Optional.of(is.path() + " was added since the last build");
      }
    }
    return Optional.empty();
  }

  /**
   * Whether {@code root} is generated by the build: below its {@code buildDir}, or below the {@code
   * build} or {@code target} default. The one rule the fingerprint and the Maven plugin's late-root
   * check share.
   *
   * @param projectDir the project directory
   * @param buildDir the build's own output directory
   * @param root a source root
   * @return {@code true} for a generated root
   */
  public static boolean generated(Path projectDir, Path buildDir, Path root) {
    Path absolute = root.toAbsolutePath();
    if (absolute.startsWith(buildDir.toAbsolutePath())) {
      return true;
    }
    for (String dir : GENERATED) {
      if (absolute.startsWith(projectDir.toAbsolutePath().resolve(dir))) {
        return true;
      }
    }
    return false;
  }

  static String relative(Path projectDir, Path path) {
    try {
      return normalize(projectDir.relativize(path).toString());
    } catch (IllegalArgumentException e) {
      return normalize(path.toAbsolutePath().toString());
    }
  }

  static String normalize(String path) {
    return path.replace('\\', '/');
  }

  static String digest(byte[] content) {
    try {
      return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(content));
    } catch (NoSuchAlgorithmException e) {
      throw new IllegalStateException("every JDK has SHA-256", e);
    }
  }
}
