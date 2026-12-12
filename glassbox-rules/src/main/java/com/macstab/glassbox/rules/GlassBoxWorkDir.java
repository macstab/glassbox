/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.rules;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

/**
 * The directory below a project a Gradle or Maven build writes {@code policy.json}, the opened
 * classes' location marker and the opened library copies to, whatever the build directory's name:
 * {@code build/glassbox} and {@code target/glassbox} are the defaults, checked first for speed and
 * determinism; a custom Gradle {@code layout.buildDirectory} or Maven {@code
 * project.build.directory} puts it below another direct subdirectory of the project instead.
 */
public final class GlassBoxWorkDir {

  /** The default of the Gradle plugin, relative to the project directory. */
  static final String GRADLE_DEFAULT = "build/glassbox";

  /** The default of the Maven plugin, relative to the project directory. */
  static final String MAVEN_DEFAULT = "target/glassbox";

  /** The defaults, relative to the project directory. */
  public static final List<String> DEFAULTS = List.of(GRADLE_DEFAULT, MAVEN_DEFAULT);

  /**
   * How many directories the scan cache below keeps: an IDE session that walks many projects (a
   * large workspace, a monorepo) must not grow it without bound; the least recently used entry is
   * dropped first.
   */
  private static final int MAX_ENTRIES = 2_000;

  /**
   * The direct children of a directory, by the directory's own last modified time: a new
   * subdirectory (a build writing its first custom work directory there) changes that time, so the
   * listing is redone without waiting for anything to expire. Only the listing is cached; each
   * child's own {@code glassbox} subdirectory is checked fresh on every call, since a build can
   * write its work directory inside a child that already existed (the child's own modified time
   * changes, not this directory's).
   */
  private static final Map<Path, Scan> SCANS =
      Collections.synchronizedMap(
          new LinkedHashMap<>(16, 0.75f, true) {
            @Override
            protected boolean removeEldestEntry(Map.Entry<Path, Scan> eldest) {
              return size() > MAX_ENTRIES;
            }
          });

  /**
   * How much older than the scan a directory's modification time must be for the listing to be
   * trusted: the same racy window {@link SourceFingerprint} uses. On a file system with 1-2 second
   * timestamps a folder created in the tick of the scan leaves the time unchanged.
   */
  private static final long RACY_WINDOW_MILLIS = 2_000;

  private record Scan(FileTime modified, long scannedAt, List<Path> children) {}

  private GlassBoxWorkDir() {}

  /**
   * The existing work directory candidates directly below {@code dir}: the defaults, in order, then
   * every other direct subdirectory's own {@code glassbox} directory, newest (by its own last
   * modified time) first, for the rare case more than one build wrote there.
   *
   * @param dir a project directory, or an ancestor to check on the way up to one
   * @return the candidates, possibly empty
   */
  public static List<Path> candidates(Path dir) {
    List<Path> result = new ArrayList<>();
    for (String location : DEFAULTS) {
      Path candidate = dir.resolve(location);
      if (Files.isDirectory(candidate)) {
        result.add(candidate);
      }
    }
    for (Path candidate : custom(dir)) {
      if (!result.contains(candidate)) {
        result.add(candidate);
      }
    }
    return result;
  }

  /**
   * The direct subdirectories of {@code dir} with their own {@code glassbox} directory, newest
   * first. The listing of {@code dir} itself is cached once per version of {@code dir} (its own
   * last modified time): a directory without a GlassBox work directory of its own is otherwise
   * rescanned on every call, once per ancestor {@link PolicyFiles#near} walks past on the way to
   * the project root; each child's {@code glassbox} subdirectory is still checked fresh.
   */
  private static List<Path> custom(Path dir) {
    List<Path> custom = new ArrayList<>();
    for (Path child : children(dir)) {
      Path candidate = child.resolve("glassbox");
      if (Files.isDirectory(candidate)) {
        custom.add(candidate);
      }
    }
    custom.sort(Comparator.comparingLong(GlassBoxWorkDir::modified).reversed());
    return custom;
  }

  private static List<Path> children(Path dir) {
    FileTime modified;
    try {
      modified = Files.getLastModifiedTime(dir);
    } catch (IOException e) {
      return List.of();
    }
    Scan cached = SCANS.get(dir);
    if (cached != null
        && cached.modified().equals(modified)
        && modified.toMillis() < cached.scannedAt() - RACY_WINDOW_MILLIS) {
      return cached.children();
    }
    long scannedAt = System.currentTimeMillis();
    List<Path> children = list(dir);
    SCANS.put(dir, new Scan(modified, scannedAt, children));
    return children;
  }

  private static List<Path> list(Path dir) {
    try (Stream<Path> children = Files.list(dir)) {
      return children.toList();
    } catch (IOException e) {
      // dir does not exist or is unreadable: no custom candidates, the defaults above still apply.
      return List.of();
    }
  }

  private static long modified(Path dir) {
    try {
      return Files.getLastModifiedTime(dir).toMillis();
    } catch (IOException e) {
      return -1;
    }
  }
}
