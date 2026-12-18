/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.gradle.internal;

import java.util.List;

import org.gradle.api.Project;
import org.gradle.api.tasks.SourceSet;

import com.macstab.glassbox.gradle.GlassBoxExtension;
import com.macstab.glassbox.rules.Policy;

/** Sets the conventions (default values) of the {@code glassbox} extension. */
public final class ExtensionDefaults {

  /** Gradle property that allows GlassBox's test API and engine in the main code (GB0212). */
  static final String ALLOW_IN_MAIN_PROPERTY = "glassbox.allowGlassBoxInMain";

  /** Environment variable with the same effect as {@link #ALLOW_IN_MAIN_PROPERTY}. */
  static final String ALLOW_IN_MAIN_VARIABLE = "GLASSBOX_ALLOW_GLASSBOX_IN_MAIN";

  private ExtensionDefaults() {}

  /** Sets the conventions of the extension of a project. */
  public static void apply(Project project, GlassBoxExtension extension) {
    extension.getSuites().convention(List.of(SourceSet.TEST_SOURCE_SET_NAME));
    extension.getFailOnLeak().convention(true);
    extension
        .getAllowGlassBoxInMain()
        .convention(
            project
                .getProviders()
                .gradleProperty(ALLOW_IN_MAIN_PROPERTY)
                .orElse(project.getProviders().environmentVariable(ALLOW_IN_MAIN_VARIABLE))
                .map(value -> Boolean.parseBoolean(value.trim()))
                .orElse(false));
    extension.getJavacPlugin().convention(true);
    extension.getAllowAccept().convention(true);
    extension.getCloseExpired().convention(false);
    extension.getRequiredAttributes().convention(List.of());
    extension.getRequiredAudit().convention(List.of());
    extension.getFrameworkPackages().convention(Policy.DEFAULT_FRAMEWORK_PACKAGES);
  }
}
