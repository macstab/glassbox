/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.maven;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.nio.file.Path;

import org.apache.maven.execution.MavenSession;
import org.apache.maven.model.Plugin;
import org.apache.maven.plugin.MojoExecution;
import org.apache.maven.project.MavenProject;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class CoverageTranslationTest {

  @TempDir Path dir;

  @Test
  void aDestinationThatIsNoPathIsRecordedAsACoverageFailureInsteadOfThrown() {
    MavenProject project = new MavenProject();
    project.setFile(new File(dir.toFile(), "pom.xml"));
    project.setContextValue(ContextKeys.OPENED_CLASSES, dir.resolve("opened").toString());
    project
        .getProperties()
        .setProperty("argLine", "-javaagent:/agents/jacocoagent.jar=destfile=jacoco\0.exec");
    MavenSession session = GlassBoxExtensionTest.session(project);
    MojoExecution execution = new MojoExecution(new Plugin(), "test", "default-test");

    CoverageTranslation.afterTests(session, project, execution);

    assertTrue(
        String.valueOf(project.getContextValue(ContextKeys.COVERAGE_FAILURE))
            .startsWith("GlassBox: "));
  }

  @Test
  void aFailureBeforeVerifyIsReportedByVerifyAndNeedsNoExplanation() {
    String warning =
        CoverageTranslation.warning("shop", "GlassBox: Cannot translate x.", false, false);

    assertTrue(warning.contains("The coverage recorded for shop is wrong"), warning);
    assertFalse(warning.contains("does not fail"), warning);
  }

  @Test
  void aFailureAfterVerifyUnderTheConcurrentBuilderNamesTheBuilder() {
    String warning =
        CoverageTranslation.warning("shop", "GlassBox: Cannot translate x.", true, true);

    assertTrue(warning.contains("GlassBox: Cannot translate x."), warning);
    assertTrue(warning.contains("coverage of the integration tests is wrong"), warning);
    assertTrue(warning.contains("build does not fail"), warning);
    assertTrue(warning.contains("Maven 4's concurrent builder"), warning);
    assertTrue(warning.contains("leak check runs before the integration tests"), warning);
  }

  @Test
  void aFailureAfterVerifyWithAnotherBuilderDoesNotBlameTheConcurrentBuilder() {
    String warning =
        CoverageTranslation.warning("shop", "GlassBox: Cannot translate x.", true, false);

    assertTrue(warning.contains("GlassBox: Cannot translate x."), warning);
    assertTrue(warning.contains("build does not fail"), warning);
    assertTrue(warning.contains("glassbox:verify ran before the integration tests"), warning);
    assertTrue(warning.contains("bind glassbox:verify after integration-test"), warning);
    assertFalse(warning.contains("concurrent"), warning);
  }
}
