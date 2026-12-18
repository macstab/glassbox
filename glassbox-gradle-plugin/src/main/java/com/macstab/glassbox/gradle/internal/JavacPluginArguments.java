/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.gradle.internal;

import java.io.File;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.List;

import org.gradle.api.file.ConfigurableFileCollection;
import org.gradle.api.file.RegularFileProperty;
import org.gradle.api.provider.Property;
import org.gradle.api.tasks.Input;
import org.gradle.api.tasks.InputFile;
import org.gradle.api.tasks.InputFiles;
import org.gradle.api.tasks.PathSensitive;
import org.gradle.api.tasks.PathSensitivity;
import org.gradle.process.CommandLineArgumentProvider;

/**
 * Adds {@code -Xplugin:GlassBox policy=<file URI> access=<file URI> ...} to a compile task, with
 * {@code version=<project version>} when the policy requires {@code until}.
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

  /**
   * Which code the task compiles: {@code main} or {@code test}. Main code must not use the test API
   * (GB0212).
   *
   * @return the scope
   */
  @Input
  public abstract Property<String> getScope();

  /**
   * Whether GlassBox's test API and engine may reach the main code (GB0212); downgrades the finding
   * to a warning for {@code scope=main}. Default: {@code false}.
   *
   * @return the flag
   */
  @Input
  public abstract Property<Boolean> getAllowGlassBoxInMain();

  /**
   * Whether the plugin runs at all. Evaluated at execution, after the whole project configured, so
   * that {@code glassbox { javacPlugin = ... }} and {@code glassbox { suites = ... } } take effect
   * regardless of when the compile task was realized. Default: {@code true}.
   *
   * @return the flag
   */
  @Input
  public abstract Property<Boolean> getEnabled();

  /**
   * The project version {@code until} is checked against, empty unless the policy requires {@code
   * until}: a build that never looks at the version must not see it as an input of the compilation.
   *
   * @return the version, or empty
   */
  @Input
  public abstract Property<String> getProjectVersion();

  @Override
  public Iterable<String> asArguments() {
    if (!getEnabled().get()) {
      return List.of();
    }
    StringBuilder argument =
        new StringBuilder("-Xplugin:GlassBox policy=")
            .append(getPolicyFile().get().getAsFile().toURI());
    argument.append(" scope=").append(getScope().get());
    for (File access : getAccessFiles().getFiles()) {
      argument.append(" access=").append(access.toURI());
    }
    if (getAllowGlassBoxInMain().get()) {
      argument.append(" allowMain=true");
    }
    if (!getProjectVersion().getOrElse("").isBlank()) {
      argument
          .append(" version=")
          .append(
              // The plug-in decodes only %XX, so a blank must not become "+".
              URLEncoder.encode(getProjectVersion().get(), StandardCharsets.UTF_8)
                  .replace("+", "%20"));
    }
    return List.of(argument.toString());
  }
}
