/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.core;

import java.nio.file.Path;
import java.util.List;
import java.util.Objects;

import com.macstab.glassbox.rules.Policy;

/**
 * Options of a transformation.
 *
 * @param policy the project policy
 * @param classpath directories and jars used to resolve supertypes outside the transformed classes,
 *     typically the compile classpath of the main source set; the running JDK is always searched
 * @param sourceRoots the source directories of the transformed classes, or of the test sources with
 *     the {@code @GlassBoxFor} declarations; findings name the file and line there. Without them,
 *     findings have no source location
 */
public record Options(Policy policy, List<Path> classpath, List<Path> sourceRoots) {

  /**
   * Creates options, copying the lists.
   *
   * @param policy the project policy
   * @param classpath the classpath for hierarchy lookups
   * @param sourceRoots the source directories
   */
  public Options {
    Objects.requireNonNull(policy, "policy");
    classpath = List.copyOf(classpath);
    sourceRoots = List.copyOf(sourceRoots);
  }

  /**
   * Creates options without source directories.
   *
   * @param policy the project policy
   * @param classpath the classpath for hierarchy lookups
   */
  public Options(Policy policy, List<Path> classpath) {
    this(policy, classpath, List.of());
  }

  /**
   * Returns options with the default policy, no classpath and no source directories.
   *
   * @return the default options
   */
  public static Options defaults() {
    return new Options(Policy.defaults(), List.of());
  }

  /**
   * Returns a copy with another policy.
   *
   * @param newPolicy the policy
   * @return the new options
   */
  public Options withPolicy(Policy newPolicy) {
    return new Options(newPolicy, classpath, sourceRoots);
  }

  /**
   * Returns a copy with another classpath.
   *
   * @param newClasspath the classpath
   * @return the new options
   */
  public Options withClasspath(List<Path> newClasspath) {
    return new Options(policy, newClasspath, sourceRoots);
  }

  /**
   * Returns a copy with other source directories.
   *
   * @param newSourceRoots the source directories
   * @return the new options
   */
  public Options withSourceRoots(List<Path> newSourceRoots) {
    return new Options(policy, classpath, newSourceRoots);
  }
}
