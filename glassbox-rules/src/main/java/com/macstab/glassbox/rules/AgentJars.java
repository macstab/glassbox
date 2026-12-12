/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.rules;

import java.io.IOException;
import java.nio.file.Path;
import java.util.jar.JarFile;

import org.jspecify.annotations.Nullable;

/**
 * The version of a GlassBox IDE agent and what an IDE plugin does with it: the agent publishes the
 * version of its jar in the system property that marks it as running, and the plugin, at startup,
 * compares it with the version of the agent it bundles. An agent that runs while its plugin was
 * updated is outdated, and the plugin offers to update it.
 */
public final class AgentJars {

  /** What an IDE plugin does at startup about the agent. */
  public enum Action {
    /** The agent runs and is the one of the plugin, or the plugin has nothing to offer. */
    NONE,
    /** No agent runs: offer to add it. */
    ADD,
    /** An older agent runs: offer to update it. */
    UPDATE
  }

  /**
   * The version an agent publishes when its jar does not say: a marker of agents of releases that
   * published {@code "true"}, and of a jar built without a version.
   */
  public static final String UNKNOWN = "unknown";

  private AgentJars() {}

  /**
   * The version of an agent jar, from its manifest.
   *
   * @param jar the agent jar
   * @return its {@code Implementation-Version}, or {@code null} if the jar has none or cannot be
   *     read
   */
  public static @Nullable String version(Path jar) {
    try (JarFile file = new JarFile(jar.toFile())) {
      var manifest = file.getManifest();
      return manifest == null
          ? null
          : manifest.getMainAttributes().getValue("Implementation-Version");
    } catch (IOException e) {
      return null;
    }
  }

  /**
   * What the plugin does at startup.
   *
   * @param running the value of the marker property, or {@code null} if no agent runs
   * @param bundled the version of the agent jar the plugin bundles, or {@code null} if unknown
   * @param declined whether the user chose not to be asked to add the agent; an update of an agent
   *     already configured is offered all the same
   * @return the action
   */
  public static Action decide(
      @Nullable String running, @Nullable String bundled, boolean declined) {
    if (running == null) {
      return declined ? Action.NONE : Action.ADD;
    }
    return bundled == null || running.equals(bundled) ? Action.NONE : Action.UPDATE;
  }
}
