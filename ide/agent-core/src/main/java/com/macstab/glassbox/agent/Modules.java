/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.agent;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Stream;

import org.jspecify.annotations.Nullable;

/**
 * Which module of the build a type belongs to, as far as a compiler in the IDE can tell: the build
 * opens a {@code @GlassBox} member only in the test copy of the module that declares it and tests
 * every other module against the original class, so only the tests of that module, its main code
 * and its other source sets (suites), may see it.
 *
 * <p>A module is its project directory: the nearest directory at or above a file that holds a
 * Gradle or Maven build file or a source set ({@code src/<set>/java}, {@code kotlin}, {@code
 * groovy} or {@code scala}). A type belongs to a module if its source file, class file or jar lies
 * in that directory and not in a module below it, or if one of the module's source sets holds its
 * source file: the compiler of NetBeans reads the other classes of a project from a cache of its
 * own, outside the project.
 */
public final class Modules {

  private static final List<String> BUILD_FILES =
      List.of(
          "build.gradle.kts", "build.gradle", "settings.gradle.kts", "settings.gradle", "pom.xml");

  private static final List<String> LANGUAGES = List.of("java", "kotlin", "groovy", "scala");

  /**
   * How long a directory's project is reused: compilers ask on every access check, and a build file
   * or a source set appears rarely while the IDE runs.
   */
  private static final long LOOKUP_MILLIS = 2_000;

  /** How many directories the cache keeps, least recently used dropped first. */
  private static final int MAX_ENTRIES = 2_000;

  private record Lookup(Optional<Path> project, long at) {}

  private static final Map<Path, Lookup> PROJECTS =
      Collections.synchronizedMap(
          new LinkedHashMap<>(16, 0.75f, true) {
            @Override
            protected boolean removeEldestEntry(Map.Entry<Path, Lookup> eldest) {
              return size() > MAX_ENTRIES;
            }
          });

  private Modules() {}

  /**
   * Tells whether the module of an accessing file declares a type.
   *
   * @param accessing the accessing source file
   * @param location the type's source file, class file or jar, {@code null} if unknown
   * @param topLevel the binary name of the type's top-level type
   * @return {@code true} if the type lies in the accessing file's project or that project's source
   *     sets hold it; also for an accessing file outside every project, which no build tests
   */
  public static boolean declares(Path accessing, @Nullable Path location, String topLevel) {
    Path project = projectOf(accessing);
    if (project == null || (location != null && project.equals(projectOf(location)))) {
      return true;
    }
    String source = topLevel.replace('.', '/') + ".java";
    return sourceSets(project).stream().anyMatch(root -> Files.isRegularFile(root.resolve(source)));
  }

  /**
   * The project directory of a file, without symbolic links: a compiler may name the same file with
   * and without them.
   */
  private static @Nullable Path projectOf(Path file) {
    Path parent = file.toAbsolutePath().normalize().getParent();
    if (parent == null) {
      return null;
    }
    Path start = real(parent);
    long now = System.currentTimeMillis();
    Lookup lookup = PROJECTS.get(start);
    if (lookup == null || now - lookup.at() > LOOKUP_MILLIS) {
      lookup = new Lookup(Optional.ofNullable(locate(start)), now);
      PROJECTS.put(start, lookup);
    }
    return lookup.project().orElse(null);
  }

  private static @Nullable Path locate(Path start) {
    for (Path dir = start; dir != null; dir = dir.getParent()) {
      if (isProject(dir)) {
        // Found above a start that does not exist, it is not resolved yet.
        return real(dir);
      }
    }
    return null;
  }

  private static boolean isProject(Path dir) {
    return BUILD_FILES.stream().anyMatch(file -> Files.isRegularFile(dir.resolve(file)))
        || !sourceSets(dir).isEmpty();
  }

  /** The source set directories of a project directory, such as {@code src/test/java}. */
  private static List<Path> sourceSets(Path dir) {
    List<Path> roots = new ArrayList<>();
    Path src = dir.resolve("src");
    if (!Files.isDirectory(src)) {
      return roots;
    }
    try (Stream<Path> sets = Files.list(src)) {
      sets.forEach(set ->
          LANGUAGES.stream().map(set::resolve).filter(Files::isDirectory).forEach(roots::add));
    } catch (IOException e) {
      // Not readable: no source sets.
    }
    return roots;
  }

  /** The directory without symbolic links; as it is if it does not exist, such as a cache's. */
  private static Path real(Path dir) {
    try {
      return dir.toRealPath();
    } catch (IOException e) {
      return dir;
    }
  }
}
