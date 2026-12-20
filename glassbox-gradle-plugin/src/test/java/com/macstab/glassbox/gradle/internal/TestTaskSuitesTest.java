/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.gradle.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;

import org.gradle.api.GradleException;
import org.gradle.api.Project;
import org.gradle.api.plugins.JavaPluginExtension;
import org.gradle.api.tasks.SourceSet;
import org.gradle.api.tasks.SourceSetContainer;
import org.gradle.api.tasks.testing.Test;
import org.gradle.testfixtures.ProjectBuilder;
import org.junit.jupiter.api.BeforeEach;

import com.macstab.glassbox.gradle.GlassBoxExtension;

class TestTaskSuitesTest {

  private Project project;
  private SourceSetContainer sourceSets;
  private GlassBoxExtension extension;

  @BeforeEach
  void project() {
    project = ProjectBuilder.builder().build();
    project.getPluginManager().apply("java");
    sourceSets = project.getExtensions().getByType(JavaPluginExtension.class).getSourceSets();
    sourceSets.create("integrationTest");
    sourceSets.create("fixtures");
    extension = project.getExtensions().create("glassbox", GlassBoxExtension.class);
    extension.getSuites().set(List.of("test", "integrationTest"));
  }

  private Test testTask(String name, String... suites) {
    Test task = project.getTasks().register(name, Test.class).get();
    task.setTestClassesDirs(
        project.files(
            List.of(suites).stream()
                .map(suite -> sourceSets.getByName(suite).getOutput().getClassesDirs())
                .toArray()));
    return task;
  }

  @org.junit.jupiter.api.Test
  void aTestTaskNamedLikeAConfiguredSuiteRunsIt() {
    Test task = (Test) project.getTasks().getByName("test");

    assertThat(TestTaskSuites.configuredSuite(task, sourceSets, extension))
        .map(SourceSet::getName)
        .contains("test");
  }

  @org.junit.jupiter.api.Test
  void aTestTaskNamedLikeASourceSetThatIsNoSuiteRunsNone() {
    Test task = testTask("fixtures", "fixtures");

    assertThat(TestTaskSuites.configuredSuite(task, sourceSets, extension)).isEmpty();
  }

  @org.junit.jupiter.api.Test
  void anotherTestTaskRunsTheSuiteWhoseClassesItExecutes() {
    Test task = testTask("testJdk17", "integrationTest");

    assertThat(TestTaskSuites.configuredSuite(task, sourceSets, extension))
        .map(SourceSet::getName)
        .contains("integrationTest");
  }

  @org.junit.jupiter.api.Test
  void theClassesOfTheMainSourceSetOrOfASourceSetThatIsNoSuiteMakeNoSuite() {
    Test task = testTask("mainAndFixtures", "main", "fixtures");

    assertThat(TestTaskSuites.configuredSuite(task, sourceSets, extension)).isEmpty();
  }

  @org.junit.jupiter.api.Test
  void aTestTaskThatRunsTheClassesOfTwoSuitesIsRefused() {
    Test task = testTask("allTests", "test", "integrationTest");

    assertThatThrownBy(() -> TestTaskSuites.configuredSuite(task, sourceSets, extension))
        .isInstanceOf(GradleException.class)
        .hasMessage(
            "GlassBox: the test task allTests runs the classes of more than one suite"
                + " (integrationTest, test); give every suite its own test task.");
  }
}
