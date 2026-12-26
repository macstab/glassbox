/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.gradle.internal;

import java.util.concurrent.atomic.AtomicBoolean;

import org.gradle.api.logging.Logger;
import org.gradle.api.provider.Property;
import org.gradle.api.services.BuildService;
import org.gradle.api.services.BuildServiceParameters;

import com.macstab.glassbox.rules.RuleId;

/**
 * Announces, once per project and build, that a check is switched off: {@code failOnLeak = false}
 * ({@code GB0602}) and {@code allowGlassBoxInMain = true} ({@code GB0212}). One service per
 * project; every archive task and {@code verifyGlassBoxNoLeak} ask it, at execution time, so every
 * build that builds an archive or verifies warns, also when the configuration cache is reused or
 * every archive is {@code UP-TO-DATE}, and the first one to ask is the only one that logs.
 */
public abstract class DisabledCheckWarnings
    implements BuildService<DisabledCheckWarnings.Parameters> {

  /** The settings of the project. */
  public interface Parameters extends BuildServiceParameters {
    /**
     * @return {@code glassbox.failOnLeak}
     */
    Property<Boolean> getFailOnLeak();

    /**
     * @return {@code glassbox.allowGlassBoxInMain}
     */
    Property<Boolean> getAllowGlassBoxInMain();
  }

  private final AtomicBoolean announced = new AtomicBoolean();

  /** Creates the service; Gradle instantiates it. */
  public DisabledCheckWarnings() {}

  /**
   * Logs the warnings for the switched-off checks, unless this build already did.
   *
   * @param logger the logger of the task (or project) that asks
   */
  public void announce(Logger logger) {
    if (!announced.compareAndSet(false, true)) {
      return;
    }
    if (!getParameters().getFailOnLeak().get()) {
      logger.warn(
          "GlassBox: [{}] leak verification is disabled (glassbox.failOnLeak = false)",
          RuleId.GB0602);
    }
    if (getParameters().getAllowGlassBoxInMain().get()) {
      logger.warn(
          "GlassBox: [{}] the check that GlassBox's test API and engine stay out of the main code"
              + " is disabled (glassbox.allowGlassBoxInMain = true)",
          RuleId.GB0212);
    }
  }
}
