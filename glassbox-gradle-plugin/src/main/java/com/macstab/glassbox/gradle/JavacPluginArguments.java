/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.gradle;

import java.util.List;

import org.gradle.api.file.RegularFileProperty;
import org.gradle.api.tasks.InputFile;
import org.gradle.api.tasks.PathSensitive;
import org.gradle.api.tasks.PathSensitivity;
import org.gradle.process.CommandLineArgumentProvider;

/**
 * Adds {@code -Xplugin:GlassBox policy=<file URI>} to a compile task.
 *
 * <p>The policy is a declared input with {@link PathSensitivity#NONE}, so the absolute path in the
 * argument does not end up in the build-cache key and builds stay relocatable.
 */
public abstract class JavacPluginArguments implements CommandLineArgumentProvider {

  /** Creates the provider; Gradle instantiates it. */
  public JavacPluginArguments() {}

  /**
   * The policy file.
   *
   * @return the policy file
   */
  @InputFile
  @PathSensitive(PathSensitivity.NONE)
  public abstract RegularFileProperty getPolicyFile();

  @Override
  public Iterable<String> asArguments() {
    return List.of("-Xplugin:GlassBox policy=" + getPolicyFile().get().getAsFile().toURI());
  }
}
