/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.maven;

import com.macstab.glassbox.core.CoverageTranslator;
import java.io.UncheckedIOException;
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
   * Translates the execution data of a finished test run.
   *
   * @param session the build session
   * @param project the project, with its original output directory restored
   * @param execution the Surefire or Failsafe execution that ran the tests
   * @throws IllegalStateException if a file cannot be translated; it is left as it is
   */
  static void afterTests(MavenSession session, MavenProject project, MojoExecution execution) {
    if (!(project.getContextValue(GlassBoxExtension.OPENED_CLASSES) instanceof String opened)) {
      return;
    }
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
    if (project.getContextValue(GlassBoxExtension.LIBRARIES) instanceof String libraries) {
      originals.add(Path.of(libraries, "original"));
      openedDirs.add(Path.of(libraries, "opened"));
    }
    Map<Long, Long> ids = CoverageTranslator.classIds(originals, openedDirs);
    for (Path file : files) {
      try {
        int translated = CoverageTranslator.translate(file, ids);
        if (translated > 0) {
          LOG.info(
              "GlassBox: translated {} class id(s) in {} to the original classes",
              translated,
              file);
        }
      } catch (UncheckedIOException e) {
        throw new IllegalStateException("GlassBox: " + e.getMessage(), e);
      }
    }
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
