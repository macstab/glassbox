/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.maven;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Properties;

import org.apache.maven.execution.MavenSession;
import org.apache.maven.plugin.MojoExecution;
import org.apache.maven.project.MavenProject;
import org.codehaus.plexus.util.xml.Xpp3Dom;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.macstab.glassbox.core.CoverageTranslator;

/**
 * Translates the JaCoCo execution data of a Surefire or Failsafe run, recorded against the opened
 * classes, to the ids of the original classes ({@link CoverageTranslator}), so every report reads
 * the compiler output: {@code jacoco:report}, {@code report-aggregate}, Sonar, IDEs.
 *
 * <p>The files are the destinations of the JaCoCo agents the run was started with: every {@code
 * -javaagent:} of a jar named {@code *jacoco*} in the project and user properties (where {@code
 * jacoco:prepare-agent} and {@code prepare-agent-integration} put the agent, under any {@code
 * propertyName}) and in the execution's {@code argLine}. A relative {@code destfile} is resolved
 * against the project directory, the default working directory of the test JVMs.
 */
final class CoverageTranslation {

  private static final Logger LOG = LoggerFactory.getLogger(CoverageTranslation.class);

  private CoverageTranslation() {}

  /**
   * Translates the execution data of a finished test run. A file that cannot be translated, or a
   * destination that cannot be read from the agent arguments, is left as it is and recorded in the
   * project ({@link ContextKeys#COVERAGE_FAILURE}) for {@link VerifyMojo} to report, and logged as
   * a warning: nothing in this build may run {@code glassbox:verify} (for example {@code mvn
   * test}), and an exception thrown from the listener would stop the whole reactor as an internal
   * error.
   *
   * @param session the build session
   * @param project the project, with its original output directory restored
   * @param execution the Surefire or Failsafe execution that ran the tests
   */
  static void afterTests(MavenSession session, MavenProject project, MojoExecution execution) {
    if (!(project.getContextValue(ContextKeys.OPENED_CLASSES) instanceof String opened)) {
      return;
    }
    try {
      List<Path> files =
          CoverageTranslator.destinationFiles(
                  project.getBasedir().toPath(), agentArguments(session, project, execution))
              .stream()
              .filter(Files::isRegularFile)
              .toList();
      if (files.isEmpty()) {
        return;
      }
      List<Path> originals = new ArrayList<>();
      List<Path> openedDirs = new ArrayList<>();
      originals.add(Path.of(project.getBuild().getOutputDirectory()));
      openedDirs.add(Path.of(opened));
      if (project.getContextValue(ContextKeys.LIBRARIES) instanceof String libraries) {
        originals.add(Path.of(libraries, "original"));
        openedDirs.add(Path.of(libraries, "opened"));
      }
      Map<Long, Long> ids = CoverageTranslator.classIds(originals, openedDirs);
      for (Path file : files) {
        int translated = CoverageTranslator.translate(file, ids);
        if (translated > 0) {
          LOG.info(
              "GlassBox: translated {} class id(s) in {} to the original classes",
              translated,
              file);
        }
      }
    } catch (RuntimeException e) {
      // The warning has the message only; the stack trace tells a GlassBox bug from a bad file.
      LOG.debug("GlassBox: the coverage translation failed", e);
      String message = "GlassBox: " + e.getMessage();
      LOG.warn(
          warning(
              project.getArtifactId(), message, verifyRan(project), concurrentBuilder(project)));
      recordFailure(project, message);
    }
  }

  private static boolean concurrentBuilder(MavenProject project) {
    return project.getContextValue(ContextKeys.CONCURRENT_SESSION) != null;
  }

  private static boolean verifyRan(MavenProject project) {
    return project.getContextValue(ContextKeys.VERIFIED) != null;
  }

  /**
   * The warning for a file that could not be translated. If {@code glassbox:verify} already ran for
   * the project, it says why the build still passes: nothing is left to report the failure. Under
   * Maven 4's concurrent builder that is by design (the leak check runs at {@code after:package},
   * before the integration tests, a known limit); with another builder it is the project's own
   * binding of {@code verify} before the integration tests, which the warning says how to change.
   */
  static String warning(
      String artifactId, String message, boolean verifyRan, boolean concurrentBuilder) {
    String wrong =
        message
            + " The coverage recorded for "
            + artifactId
            + " is wrong: classes opened by GlassBox are reported under other ids than the compiler"
            + " output.";
    if (!verifyRan) {
      return wrong;
    }
    return concurrentBuilder
        ? wrong
            + " The build does not fail on it because glassbox:verify already ran: under Maven 4's"
            + " concurrent builder the leak check runs before the integration tests (after:package),"
            + " so the coverage of the integration tests is wrong although the build is green."
        : wrong
            + " The build does not fail on it because glassbox:verify ran before the integration"
            + " tests, so nothing is left to report it and the coverage of the integration tests is"
            + " wrong although the build is green. To fail the build on it, bind glassbox:verify"
            + " after integration-test (phase post-integration-test, or verify).";
  }

  private static void recordFailure(MavenProject project, String message) {
    Object earlier = project.getContextValue(ContextKeys.COVERAGE_FAILURE);
    project.setContextValue(
        ContextKeys.COVERAGE_FAILURE, earlier == null ? message : earlier + "\n" + message);
  }

  /** The values that may hold the JaCoCo agent of the test JVMs. */
  private static List<String> agentArguments(
      MavenSession session, MavenProject project, MojoExecution execution) {
    List<String> values = new ArrayList<>();
    addValues(project.getProperties(), values);
    addValues(session.getUserProperties(), values);
    Xpp3Dom configuration = execution.getConfiguration();
    Xpp3Dom argLine = configuration == null ? null : configuration.getChild("argLine");
    if (argLine != null && argLine.getValue() != null) {
      values.add(argLine.getValue());
    }
    return values;
  }

  private static void addValues(Properties properties, List<String> values) {
    for (String name : properties.stringPropertyNames()) {
      values.add(properties.getProperty(name));
    }
  }
}
