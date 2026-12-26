/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.maven;

import java.util.Arrays;
import java.util.List;
import java.util.stream.Stream;

import org.apache.maven.execution.MavenSession;
import org.apache.maven.model.Plugin;
import org.apache.maven.model.PluginExecution;
import org.apache.maven.project.MavenProject;
import org.codehaus.plexus.util.xml.Xpp3Dom;

/**
 * The one reader of GlassBox settings outside the mojos, with the precedence Maven gives a mojo
 * parameter declared as {@code @Parameter(property = "glassbox.<name>")}: a value the POM sets
 * explicitly wins (the execution's configuration, then the plugin-level one), and {@code -D} does
 * not override it. Only a parameter the POM leaves unset (or blank) reads {@code -Dglassbox.<name>}
 * on the command line, then the system properties ({@code MAVEN_OPTS}, {@code .mvn/jvm.config}),
 * then the project's own properties.
 *
 * <p>Whatever reads a setting before the mojos run (the build extension, the execution listener)
 * goes through here, so it never disagrees with the mojo that reads the same setting later.
 */
final class Settings {

  /** Environment variable that allows GlassBox's test API and engine in the main code (GB0212). */
  static final String ALLOW_IN_MAIN_ENVIRONMENT = "GLASSBOX_ALLOW_GLASSBOX_IN_MAIN";

  private Settings() {}

  /**
   * Maven's own reading of a boolean parameter: {@code true} in any case, anything else (including
   * {@code null}) is {@code false}.
   */
  static boolean isTrue(String value) {
    return Boolean.parseBoolean(value);
  }

  /**
   * Resolves a setting the way Maven resolves a parameter.
   *
   * @param property the user property that feeds the parameter when the POM does not set it
   * @param explicit what the POM sets, strongest first; {@code null}, blank and an unresolved
   *     {@code ${...}} expression (what the plugin descriptor puts in for an unset parameter) count
   *     as unset
   * @return the trimmed value, or {@code null} if nothing sets it
   */
  static String resolve(
      MavenSession session, MavenProject project, String property, String... explicit) {
    for (String value : explicit) {
      if (isSet(value) && !value.contains("${")) {
        return value.trim();
      }
    }
    for (String value :
        new String[] {
          session.getUserProperties().getProperty(property),
          session.getSystemProperties().getProperty(property),
          project.getProperties().getProperty(property),
        }) {
      if (isSet(value)) {
        return value.trim();
      }
    }
    return null;
  }

  /**
   * A setting of this plugin, {@code glassbox.<name>} on the command line or {@code <name>} in the
   * POM. Maven has interpolated the POM by now, so a {@code ${...}} still in it names nothing Maven
   * knows ({@code <skip>${undefined}</skip>}): the POM sets the parameter, Maven finds no value for
   * it and gives the mojo the parameter's default, never {@code -Dglassbox.<name>}.
   *
   * @param execution the execution whose configuration is read first, or {@code null} for the
   *     plugin level only
   * @return the value, or {@code null} if it is not set or the parameter's default applies
   */
  static String value(
      MavenSession session,
      MavenProject project,
      Plugin plugin,
      PluginExecution execution,
      String name) {
    for (String explicit :
        new String[] {
          execution == null ? null : configValue(execution.getConfiguration(), name),
          configValue(plugin.getConfiguration(), name),
        }) {
      if (isSet(explicit)) {
        return explicit.contains("${") ? null : explicit.trim();
      }
    }
    return resolve(session, project, "glassbox." + name);
  }

  /**
   * Whether the project is left alone: every execution of the plugin resolves {@code skip} to
   * {@code true}, as Maven resolves it for that execution's goals, or, with no execution declared,
   * the plugin level does. One execution that resolves it to {@code false} keeps the project
   * active, because its goals run.
   */
  static boolean skip(MavenSession session, MavenProject project, Plugin plugin) {
    List<PluginExecution> executions = plugin.getExecutions();
    if (executions.isEmpty()) {
      return skip(session, project, plugin, null);
    }
    return executions.stream().allMatch(e -> skip(session, project, plugin, e));
  }

  /**
   * Whether {@code skip} is {@code true} for one execution, the way Maven hands it to the mojos of
   * that execution.
   *
   * @param execution the execution, or {@code null} to read the plugin level only
   */
  static boolean skip(
      MavenSession session, MavenProject project, Plugin plugin, PluginExecution execution) {
    return isTrue(value(session, project, plugin, execution, "skip"));
  }

  /** Whether the build extension adds the GlassBox javac plugin ({@code javacPlugin}). */
  static boolean javacPlugin(MavenSession session, MavenProject project, Plugin plugin) {
    String value = value(session, project, plugin, null, "javacPlugin");
    return value == null || isTrue(value);
  }

  /**
   * Whether GlassBox's test API and engine may reach the main code, for the build extension: {@code
   * allowGlassBoxInMain} set in the POM or on the command line, else the environment variable
   * {@value #ALLOW_IN_MAIN_ENVIRONMENT}, else {@code false}.
   */
  static boolean allowGlassBoxInMain(MavenSession session, MavenProject project, Plugin plugin) {
    return allowGlassBoxInMain(session, project, plugin, System.getenv(ALLOW_IN_MAIN_ENVIRONMENT));
  }

  /**
   * As {@link #allowGlassBoxInMain(MavenSession, MavenProject, Plugin)}, with the value of the
   * environment variable handed in.
   */
  static boolean allowGlassBoxInMain(
      MavenSession session, MavenProject project, Plugin plugin, String environment) {
    String value = value(session, project, plugin, null, "allowGlassBoxInMain");
    return allowGlassBoxInMain(value == null ? null : isTrue(value), environment);
  }

  /**
   * An explicit {@code allowGlassBoxInMain} beats the environment variable, which applies only when
   * nothing sets the parameter.
   *
   * @param explicit what the POM or the command line sets, or {@code null} if nothing does
   * @param environment the value of the environment variable, or {@code null}
   */
  static boolean allowGlassBoxInMain(Boolean explicit, String environment) {
    return explicit != null ? explicit : environment != null && isTrue(environment.trim());
  }

  /**
   * Whether the policy requires {@code until}: {@code requiredAttributes} lists it at plugin level
   * or in any execution. Only the POM sets that list (it has no command-line property), so there is
   * nothing else to consult.
   */
  static boolean requiresUntil(Plugin plugin) {
    return lists(plugin.getConfiguration(), "requiredAttributes", "until")
        || plugin.getExecutions().stream()
            .anyMatch(e -> lists(e.getConfiguration(), "requiredAttributes", "until"));
  }

  /**
   * Whether the list parameter {@code name} holds {@code item}, in the element form ({@code
   * <requiredAttribute>until</requiredAttribute>}) or in the comma separated text Maven converts a
   * collection from, too ({@code <requiredAttributes>value,until</requiredAttributes>}).
   */
  private static boolean lists(Object configuration, String name, String item) {
    if (!(configuration instanceof Xpp3Dom dom) || dom.getChild(name) == null) {
      return false;
    }
    Xpp3Dom list = dom.getChild(name);
    return Stream.concat(
            Arrays.stream(list.getChildren()).map(Xpp3Dom::getValue),
            list.getValue() == null
                ? Stream.<String>empty()
                : Arrays.stream(list.getValue().split(",")))
        .anyMatch(value -> value != null && item.equals(value.trim()));
  }

  /**
   * Whether {@code failOnLeak} is {@code false} for the {@code verify} goal as a whole: for every
   * execution of it, or, if none is declared, at plugin level.
   */
  static boolean failOnLeakOff(MavenSession session, MavenProject project, Plugin plugin) {
    List<PluginExecution> verifies = verifyExecutions(plugin);
    if (verifies.isEmpty()) {
      return failOnLeakOff(session, project, plugin, null);
    }
    return verifies.stream().allMatch(e -> failOnLeakOff(session, project, plugin, e));
  }

  /**
   * Whether {@code failOnLeak} is {@code false} for any execution of the {@code verify} goal, or,
   * if none is declared, at plugin level: some leak check of the project is then off.
   */
  static boolean failOnLeakOffAnywhere(MavenSession session, MavenProject project, Plugin plugin) {
    List<PluginExecution> verifies = verifyExecutions(plugin);
    if (verifies.isEmpty()) {
      return failOnLeakOff(session, project, plugin, null);
    }
    return verifies.stream().anyMatch(e -> failOnLeakOff(session, project, plugin, e));
  }

  private static List<PluginExecution> verifyExecutions(Plugin plugin) {
    return plugin.getExecutions().stream().filter(e -> e.getGoals().contains("verify")).toList();
  }

  /**
   * Whether {@code failOnLeak} is {@code false} for one {@code verify} execution, the way Maven
   * hands it to the mojo's {@code failOnLeak} parameter.
   *
   * @param execution the {@code verify} execution, or {@code null} to read the plugin level only
   */
  static boolean failOnLeakOff(
      MavenSession session, MavenProject project, Plugin plugin, PluginExecution execution) {
    String value = value(session, project, plugin, execution, "failOnLeak");
    return value != null && !isTrue(value);
  }

  /** The value of {@code <name>} in a configuration, or {@code null}. */
  static String configValue(Object configuration, String name) {
    if (configuration instanceof Xpp3Dom dom) {
      Xpp3Dom child = dom.getChild(name);
      return child == null ? null : child.getValue();
    }
    return null;
  }

  private static boolean isSet(String value) {
    return value != null && !value.isBlank();
  }
}
