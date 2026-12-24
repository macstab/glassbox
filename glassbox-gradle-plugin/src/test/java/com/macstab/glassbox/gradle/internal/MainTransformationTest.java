/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.gradle.internal;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;

import org.gradle.api.Project;
import org.gradle.api.tasks.SourceSet;
import org.gradle.api.tasks.SourceSetContainer;
import org.gradle.testfixtures.ProjectBuilder;
import org.junit.jupiter.api.Test;

import com.macstab.glassbox.gradle.GlassBoxExtension;
import com.macstab.glassbox.gradle.GlassBoxGradlePlugin;

class MainTransformationTest {

  @Test
  void aConfiguredSuiteWithoutASourceSetAddsNoTestSourceRoots() {
    Project project = ProjectBuilder.builder().build();
    project.getPluginManager().apply("java");
    project.getPluginManager().apply("com.macstab.glassbox");
    project
        .getExtensions()
        .getByType(GlassBoxExtension.class)
        .getSuites()
        .set(List.of("test", "noSuchSuite"));
    GlassBoxPolicyTask policy =
        (GlassBoxPolicyTask) project.getTasks().getByName(GlassBoxGradlePlugin.POLICY_TASK);

    assertThat(policy.getTestSourceRoots().get()).containsExactly("src/test/java");
  }

  @Test
  void theTestSourceRootsAreEveryLanguageDirectoryEvenOneThatAlsoHoldsResources() {
    Project project = ProjectBuilder.builder().build();
    project.getPluginManager().apply("groovy");
    project.getPluginManager().apply("com.macstab.glassbox");
    SourceSet test = project.getExtensions().getByType(SourceSetContainer.class).getByName("test");
    test.getResources().srcDir("src/test/java");
    test.getExtensions().add("notASourceDirectorySet", "ignored");
    GlassBoxPolicyTask policy =
        (GlassBoxPolicyTask) project.getTasks().getByName(GlassBoxGradlePlugin.POLICY_TASK);

    assertThat(policy.getTestSourceRoots().get())
        .containsExactly("src/test/java", "src/test/groovy");
  }
}
