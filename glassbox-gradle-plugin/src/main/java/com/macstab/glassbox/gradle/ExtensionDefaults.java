/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.gradle;

import java.util.List;

import org.gradle.api.Project;
import org.gradle.api.tasks.SourceSet;

import com.macstab.glassbox.rules.Policy;

/** Sets the conventions (default values) of the {@code glassbox} extension. */
final class ExtensionDefaults {

  private ExtensionDefaults() {}

  static void apply(Project project, GlassBoxExtension extension) {
    extension.getSuites().convention(List.of(SourceSet.TEST_SOURCE_SET_NAME));
    extension.getFailOnLeak().convention(true);
    extension
        .getAllowGlassBoxInMain()
        .convention(
            project
                .getProviders()
                .gradleProperty(GlassBoxGradlePlugin.ALLOW_IN_MAIN_PROPERTY)
                .orElse(
                    project
                        .getProviders()
                        .environmentVariable(GlassBoxGradlePlugin.ALLOW_IN_MAIN_VARIABLE))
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
