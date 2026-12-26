/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.maven;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.apache.maven.execution.MavenSession;
import org.apache.maven.project.MavenProject;
import org.junit.jupiter.api.Test;

class RequestedPhasesTest {

  private static RequestedPhases of(String goal) {
    return RequestedPhases.of(GlassBoxExtensionTest.session(new MavenProject(), goal));
  }

  @Test
  void installAndDeployRunNoIntegrationTestsOnMaven4sConcurrentBuilder() {
    // There they are children of "after:package", not of verify: Failsafe never runs.
    assertFalse(of("install").mayRunIntegrationTests());
    assertFalse(of("deploy").mayRunIntegrationTests());
    assertTrue(of("verify").mayRunIntegrationTests());
    assertTrue(of("integration-test").mayRunIntegrationTests());
    assertTrue(of("all").mayRunIntegrationTests());
  }

  @Test
  void withoutGoalsTheTopLevelProjectsDefaultGoalDecides() {
    MavenProject project = new MavenProject();
    project.getBuild().setDefaultGoal(" clean  verify ");
    project.setExecutionRoot(true);
    MavenSession session = GlassBoxExtensionTest.session(project);
    assertTrue(RequestedPhases.of(session).mayRunIntegrationTests());

    project.getBuild().setDefaultGoal(null);
    assertFalse(RequestedPhases.of(session).mayCompileTests());
  }

  @Test
  void theMaven4BuildAggregateCompilesNoTestsButBuildsTheArchive() {
    // rc-7: build = sources, resources, compile, ready, package.
    assertFalse(of("build").mayCompileTests());
    assertTrue(of("build").mayBuildArchive(true));
    assertTrue(of("all").mayCompileTests());
  }
}
