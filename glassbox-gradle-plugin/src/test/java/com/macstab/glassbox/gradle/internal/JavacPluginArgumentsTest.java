/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.gradle.internal;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.File;

import org.gradle.api.Project;
import org.gradle.testfixtures.ProjectBuilder;
import org.junit.jupiter.api.Test;

class JavacPluginArgumentsTest {

  private final Project project = ProjectBuilder.builder().build();

  private JavacPluginArguments arguments(String version) {
    JavacPluginArguments arguments = project.getObjects().newInstance(JavacPluginArguments.class);
    arguments.getEnabled().set(true);
    arguments.getPolicyFile().set(new File(project.getProjectDir(), "policy.json"));
    arguments.getScope().set("main");
    arguments.getAllowGlassBoxInMain().set(false);
    arguments.getProjectVersion().set(version);
    return arguments;
  }

  @Test
  void theVersionIsPercentEncodedWithABlankAsPercentTwenty() {
    String argument = arguments("2.0.0+b 5").asArguments().iterator().next();

    assertThat(argument).endsWith(" version=2.0.0%2Bb%205");
  }

  @Test
  void anEmptyVersionIsNotPassed() {
    String argument = arguments("").asArguments().iterator().next();

    assertThat(argument).doesNotContain("version=");
  }
}
