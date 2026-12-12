/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.maven;

import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.List;

import org.apache.maven.execution.MavenSession;
import org.apache.maven.model.Plugin;
import org.apache.maven.model.PluginExecution;
import org.apache.maven.project.MavenProject;

/**
 * What the test compilation of a project is configured with, so the source scan reads the test
 * sources the way {@code maven-compiler-plugin} compiles them: their encoding and their source
 * level, which decides what is a valid name ({@code var}, {@code record}) in old code. Each
 * parameter is read as Maven reads it for the compiler mojo ({@link Settings#resolve}).
 */
final class CompilerSettings {

  private static final String COMPILER = "org.apache.maven.plugins:maven-compiler-plugin";

  private CompilerSettings() {}

  /**
   * @return the encoding of the test sources: the compiler plugin's {@code encoding}, else {@code
   *     project.build.sourceEncoding}, else UTF-8
   */
  static Charset encoding(MavenSession session, MavenProject project) {
    String name =
        Settings.resolve(session, project, "encoding", configured(project, "encoding"));
    if (name == null) {
      name = Settings.resolve(session, project, "project.build.sourceEncoding");
    }
    return name == null ? StandardCharsets.UTF_8 : Charset.forName(name);
  }

  /**
   * @return the Java feature version the test sources are compiled for: {@code testRelease}, else
   *     {@code release}, else {@code testSource}, else {@code source}; {@code null} if none is set
   *     or it is no number ({@code 1.8} counts as 8)
   */
  static Integer sourceLevel(MavenSession session, MavenProject project) {
    for (String parameter : List.of("testRelease", "release", "testSource", "source")) {
      String value =
          Settings.resolve(
              session,
              project,
              "maven.compiler." + parameter,
              configured(project, parameter));
      Integer level = parse(value);
      if (level != null) {
        return level;
      }
    }
    return null;
  }

  /**
   * The values the POM gives {@code parameter}, strongest first: the {@code testCompile} execution,
   * then the plugin level.
   */
  private static String[] configured(MavenProject project, String parameter) {
    Plugin compiler = project.getPlugin(COMPILER);
    if (compiler == null) {
      return new String[0];
    }
    String execution = null;
    for (PluginExecution candidate : compiler.getExecutions()) {
      if (candidate.getGoals().contains("testCompile")) {
        execution = Settings.configValue(candidate.getConfiguration(), parameter);
        break;
      }
    }
    return new String[] {execution, Settings.configValue(compiler.getConfiguration(), parameter)};
  }

  private static Integer parse(String value) {
    if (value == null) {
      return null;
    }
    String number = value.startsWith("1.") ? value.substring(2) : value;
    try {
      return Integer.valueOf(number);
    } catch (NumberFormatException e) {
      return null;
    }
  }
}
