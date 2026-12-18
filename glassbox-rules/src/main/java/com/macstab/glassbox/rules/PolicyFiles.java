/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.rules;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.logging.Logger;

import org.jspecify.annotations.Nullable;

/**
 * The {@code policy.json} files the build plugins write, as the IDEs read them: found from a source
 * file upwards and parsed once per version of the file, since editors and the compiler agents ask
 * for the policy on every reconcile, search match and access check.
 */
public final class PolicyFiles {

  /** Where the Gradle and the Maven plugin write the policy, relative to the project directory. */
  public static final List<String> LOCATIONS =
      GlassBoxWorkDir.DEFAULTS.stream().map(dir -> dir + "/policy.json").toList();

  /**
   * The file the build writes the project version to, beside {@code policy.json}: separate, so a
   * version change does not touch the policy that every compilation takes as input. Its content is
   * the version, nothing else. A project built before this file existed has the version in the
   * policy's {@code projectVersion} instead, which is the fallback.
   */
  public static final String VERSION_FILE = "project.version";

  /**
   * The files that mark a directory as a project's own, the walk up to find its policy stops at:
   * the nearest one, so a project without a policy does not keep walking into directories outside
   * it, up to the home directory. A multi-module Gradle root often has only the {@code
   * settings.gradle(.kts)}, not a {@code build.gradle(.kts)} of its own.
   */
  private static final List<String> BUILD_FILES =
      List.of(
          "build.gradle.kts", "build.gradle", "settings.gradle.kts", "settings.gradle", "pom.xml");

  /** How long a directory's lookup result is reused: compilers ask on every access check. */
  private static final long LOOKUP_MILLIS = 2_000;

  /**
   * How much older than the read a file's modification time must be for the cached policy to be
   * trusted: the racy window {@link GlassBoxWorkDir} and {@link SourceFingerprint} use. On a file
   * system with coarse timestamps a rewrite of the same size in the tick of the first read leaves
   * time and size unchanged.
   */
  private static final long RACY_WINDOW_MILLIS = 2_000;

  /**
   * How many directories, respectively policy files, the caches below keep: an IDE session that
   * walks many projects (a large workspace, a monorepo) must not grow these without bound; the
   * least recently used entry is dropped first.
   */
  private static final int MAX_ENTRIES = 2_000;

  private static final Map<Path, Cached> CACHE = bounded();

  /** The version of each policy file the unknown-entry warning was given for. */
  private static final Map<Path, Stamp> WARNED = bounded();

  private static final Map<Path, Lookup> LOOKUPS = bounded();

  /** The identity of a file's content for the cache: its time and size, or -1 if it is absent. */
  private record Stamp(long modified, long size) {

    static Stamp of(Path file) {
      try {
        return new Stamp(Files.getLastModifiedTime(file).toMillis(), Files.size(file));
      } catch (IOException e) {
        return new Stamp(-1, -1);
      }
    }

    /** Whether a read at {@code readAt} saw the file clear of the racy window of its own save. */
    boolean settledAt(long readAt) {
      return modified < readAt - RACY_WINDOW_MILLIS;
    }
  }

  private record Cached(Stamp policyStamp, Stamp versionStamp, long readAt, Policy policy) {
    /** The stamps equal the current ones and neither file was saved within the racy window. */
    boolean validFor(Stamp policyNow, Stamp versionNow) {
      return policyStamp.equals(policyNow)
          && versionStamp.equals(versionNow)
          && policyStamp.settledAt(readAt)
          && versionStamp.settledAt(readAt);
    }
  }

  private record Lookup(@Nullable Path file, Policy policy, long at) {}

  private PolicyFiles() {}

  private static <V> Map<Path, V> bounded() {
    return Collections.synchronizedMap(
        new LinkedHashMap<>(16, 0.75f, true) {
          @Override
          protected boolean removeEldestEntry(Map.Entry<Path, V> eldest) {
            return size() > MAX_ENTRIES;
          }
        });
  }

  /**
   * The policy of the project a file belongs to: the nearest {@link GlassBoxWorkDir} in the file's
   * directory or above.
   *
   * @param file a source file or directory
   * @return the policy, or the defaults before the first build
   */
  public static Policy near(Path file) {
    Lookup lookup = lookup(file);
    return lookup == null ? Policy.defaults() : lookup.policy();
  }

  /**
   * Tells whether the project a file belongs to has a policy yet: the build writes one for every
   * project that uses GlassBox, so a project without one has not been built with it.
   *
   * @param file a source file or directory
   * @return {@code true} if {@link #near} finds a policy file
   */
  public static boolean exists(Path file) {
    Lookup lookup = lookup(file);
    return lookup != null && lookup.file() != null;
  }

  private static @Nullable Lookup lookup(Path file) {
    Path start = file.toAbsolutePath().getParent();
    if (start == null) {
      return null;
    }
    long now = System.currentTimeMillis();
    Lookup lookup = LOOKUPS.get(start);
    if (lookup == null || now - lookup.at() > LOOKUP_MILLIS) {
      // Not cached for good: the first build writes the policy while the IDE is running. The
      // policy itself, not just the file found, is cached for the window too, so a repeated call
      // within it (an access check asks for every member) does not stat the file again.
      Path found = locate(start);
      Policy policy = found == null ? Policy.defaults() : read(found);
      lookup = new Lookup(found, policy, now);
      LOOKUPS.put(start, lookup);
    }
    return lookup;
  }

  private static @Nullable Path locate(Path start) {
    for (Path dir = start; dir != null; dir = dir.getParent()) {
      // The newest policy wins, not the first candidate: after the build directory moves (say
      // layout.buildDirectory to "out") the old build/ is still there with an outdated policy. On
      // equal times the candidate order decides, so the defaults stay first.
      Path newest = null;
      long newestTime = Long.MIN_VALUE;
      for (Path work : GlassBoxWorkDir.candidates(dir)) {
        Path policy = work.resolve("policy.json");
        if (Files.isRegularFile(policy) && modified(policy) > newestTime) {
          newest = policy;
          newestTime = modified(policy);
        }
      }
      if (newest != null) {
        return newest;
      }
      if (isProjectDir(dir)) {
        return null;
      }
    }
    return null;
  }

  private static long modified(Path file) {
    try {
      return Files.getLastModifiedTime(file).toMillis();
    } catch (IOException e) {
      return Long.MIN_VALUE + 1;
    }
  }

  private static boolean isProjectDir(Path dir) {
    for (String file : BUILD_FILES) {
      if (Files.isRegularFile(dir.resolve(file))) {
        return true;
      }
    }
    return false;
  }

  /**
   * The policy with its test source roots absolute: the build writes them relative to the project
   * directory, which is two levels above the policy's own directory ({@code build/glassbox} or
   * {@code target/glassbox}).
   */
  private static Policy resolved(Policy policy, Path file) {
    Path project = file.toAbsolutePath().getParent();
    for (int i = 0; i < 2 && project != null; i++) {
      project = project.getParent();
    }
    if (project == null || policy.testSourceRoots().isEmpty()) {
      return policy;
    }
    Path base = project;
    List<String> roots =
        policy.testSourceRoots().stream()
            .map(root -> base.resolve(root).normalize().toString())
            .toList();
    return policy.withTestSourceRoots(roots);
  }

  /** The policy with the version of the version file, if it holds one, else as it is. */
  private static Policy withVersionOf(Policy policy, Path versionFile) {
    try {
      String version = Files.readString(versionFile, StandardCharsets.UTF_8).strip();
      return version.isEmpty() ? policy : policy.withProjectVersion(version);
    } catch (IOException e) {
      return policy;
    }
  }

  /**
   * A policy file, parsed once per version (time and size). An unreadable or invalid file gives the
   * defaults and is not cached, so the next build's policy is picked up.
   *
   * @param file the policy file
   * @return the policy
   */
  public static Policy read(Path file) {
    try {
      Stamp policyStamp = Stamp.of(file);
      Path versionFile = file.resolveSibling(VERSION_FILE);
      Stamp versionStamp = Stamp.of(versionFile);
      Cached cached = CACHE.get(file);
      if (cached != null && cached.validFor(policyStamp, versionStamp)) {
        return cached.policy();
      }
      long readAt = System.currentTimeMillis();
      // Inside the racy window the file is parsed again on every read, so the warning about
      // unknown entries is kept apart: it comes once per version (time and size) of the file.
      boolean warn = !policyStamp.equals(WARNED.put(file, policyStamp));
      Policy policy =
          resolved(
              PolicyJson.read(
                  Files.readString(file, StandardCharsets.UTF_8),
                  warning -> {
                    if (warn) {
                      Logger.getLogger(PolicyJson.class.getName()).warning(file + ": " + warning);
                    }
                  }),
              file);
      Policy versioned = withVersionOf(policy, versionFile);
      CACHE.put(file, new Cached(policyStamp, versionStamp, readAt, versioned));
      return versioned;
    } catch (IOException | IllegalArgumentException e) {
      return Policy.defaults();
    }
  }
}
