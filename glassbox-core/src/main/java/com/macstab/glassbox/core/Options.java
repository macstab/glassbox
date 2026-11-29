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
 */
public record Options(Policy policy, List<Path> classpath) {

  /**
   * Creates options, copying the classpath.
   *
   * @param policy the project policy
   * @param classpath the classpath for hierarchy lookups
   */
  public Options {
    Objects.requireNonNull(policy, "policy");
    classpath = List.copyOf(classpath);
  }

  /**
   * Returns options with the default policy and no classpath.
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
    return new Options(newPolicy, classpath);
  }

  /**
   * Returns a copy with another classpath.
   *
   * @param newClasspath the classpath
   * @return the new options
   */
  public Options withClasspath(List<Path> newClasspath) {
    return new Options(policy, newClasspath);
  }
}
