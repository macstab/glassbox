/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.rules;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * The {@code policy.json} files the build plugins write, as the IDEs read them: found from a source
 * file upwards and parsed once per version of the file, since editors ask for the policy on every
 * reconcile and search match.
 */
public final class PolicyFiles {

  /** Where the Gradle and the Maven plugin write the policy, relative to the project directory. */
  public static final List<String> LOCATIONS =
      List.of("build/glassbox/policy.json", "target/glassbox/policy.json");

  private static final Map<Path, Cached> CACHE = new ConcurrentHashMap<>();

  private record Cached(FileTime modified, long size, Policy policy) {}

  private PolicyFiles() {}

  /**
   * The policy of the project a file belongs to: the nearest {@link #LOCATIONS} entry in the file's
   * directory or above.
   *
   * @param file a source file or directory
   * @return the policy, or the defaults before the first build
   */
  public static Policy near(Path file) {
    for (Path dir = file.toAbsolutePath().getParent(); dir != null; dir = dir.getParent()) {
      for (String candidate : LOCATIONS) {
        Path policy = dir.resolve(candidate);
        if (Files.isRegularFile(policy)) {
          return read(policy);
        }
      }
    }
    return Policy.defaults();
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
      FileTime modified = Files.getLastModifiedTime(file);
      long size = Files.size(file);
      Cached cached = CACHE.get(file);
      if (cached != null && cached.modified().equals(modified) && cached.size() == size) {
        return cached.policy();
      }
      Policy policy = PolicyJson.read(Files.readString(file, StandardCharsets.UTF_8));
      CACHE.put(file, new Cached(modified, size, policy));
      return policy;
    } catch (IOException | IllegalArgumentException e) {
      return Policy.defaults();
    }
  }
}
