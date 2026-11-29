/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.gradle;

import java.io.File;
import java.util.List;

import org.gradle.api.file.ConfigurableFileCollection;
import org.gradle.api.file.RegularFileProperty;
import org.gradle.api.tasks.InputFile;
import org.gradle.api.tasks.InputFiles;
import org.gradle.api.tasks.PathSensitive;
import org.gradle.api.tasks.PathSensitivity;
import org.gradle.process.CommandLineArgumentProvider;

/**
 * Adds {@code -Xplugin:GlassBox policy=<file URI> access=<file URI> ...} to a compile task.
 *
 * <p>The policy and the access files are declared inputs with {@link PathSensitivity#NONE}, so the
 * absolute paths in the argument do not end up in the build-cache key and builds stay relocatable.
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

  /**
   * The opened elements whose accesses are checked; only set for test compilations.
   *
   * @return the access files
   */
  @InputFiles
  @PathSensitive(PathSensitivity.NONE)
  public abstract ConfigurableFileCollection getAccessFiles();

  @Override
  public Iterable<String> asArguments() {
    StringBuilder argument =
        new StringBuilder("-Xplugin:GlassBox policy=")
            .append(getPolicyFile().get().getAsFile().toURI());
    for (File access : getAccessFiles().getFiles()) {
      argument.append(" access=").append(access.toURI());
    }
    return List.of(argument.toString());
  }
}
