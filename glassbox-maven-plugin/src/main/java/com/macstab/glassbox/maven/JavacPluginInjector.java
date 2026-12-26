/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.maven;

import java.io.File;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

import org.apache.maven.execution.MavenSession;
import org.apache.maven.model.Dependency;
import org.apache.maven.model.Plugin;
import org.apache.maven.model.PluginExecution;
import org.apache.maven.project.MavenProject;
import org.codehaus.plexus.util.xml.Xpp3Dom;

/**
 * Adds the GlassBox javac plugin to the {@code maven-compiler-plugin} of a project.
 *
 * <ul>
 *   <li>{@code -Xplugin:GlassBox policy=<file URI> access=<file URI> access=<file URI>} is added to
 *       {@code compilerArgs}; the access files list the opened elements and exist only once the
 *       {@code transform} goal ran, so the main compilation does not check accesses,
 *   <li>{@code glassbox-javac} goes into {@code annotationProcessorPaths} if the project configures
 *       them, otherwise it is added as a {@code provided} dependency, so javac finds it on the
 *       classpath. The project's own {@code pom.xml} does not name it, but every plugin that reads
 *       the project's dependencies sees it: {@code maven-shade-plugin}'s dependency-reduced POM,
 *       which shade installs and deploys, and an SBOM that includes the provided scope list it
 *       (docs/configuration.md); a provided dependency is not transitive, so no consumer gets it.
 * </ul>
 */
final class JavacPluginInjector {

  private static final String COMPILER = "org.apache.maven.plugins:maven-compiler-plugin";
  private static final String GROUP = "com.macstab.glassbox";
  private static final String ARTIFACT = "glassbox-javac";

  /** The compiler that runs javac plug-ins: {@code maven-compiler-plugin}'s default compilerId. */
  private static final String JAVAC = "javac";

  private JavacPluginInjector() {}

  /**
   * The compilers other than javac that the compiler plugin of a project uses ({@code compilerId}
   * of an execution, else of the plugin, else {@code maven.compiler.compilerId}, read as Maven
   * reads the parameter). They ignore {@code -Xplugin:GlassBox}, so the rules only the javac plugin
   * checks are off for that compilation.
   *
   * @return the distinct compiler ids, in execution order; empty if every compilation uses javac
   */
  static List<String> otherCompilers(MavenSession session, MavenProject project) {
    Plugin compiler = project.getPlugin(COMPILER);
    if (compiler == null) {
      return List.of();
    }
    String pluginLevel = Settings.configValue(compiler.getConfiguration(), "compilerId");
    List<String> executionLevel =
        compiler.getExecutions().isEmpty()
            ? Collections.singletonList(null)
            : compiler.getExecutions().stream()
                .map(e -> Settings.configValue(e.getConfiguration(), "compilerId"))
                .toList();
    Set<String> others = new LinkedHashSet<>();
    for (String execution : executionLevel) {
      String id =
          Settings.resolve(session, project, "maven.compiler.compilerId", execution, pluginLevel);
      if (id != null && !JAVAC.equals(id)) {
        others.add(id);
      }
    }
    return List.copyOf(others);
  }

  /**
   * Adds the GlassBox javac plugin to the compiler plugin of a project.
   *
   * @param project the project
   * @param version the version of the GlassBox plugin
   * @param allowMain whether GlassBox may reach the main code
   * @param untilVersion the project version to check {@code until} against, or {@code null}: it is
   *     passed only when the policy requires {@code until}, as in the Gradle plugin
   */
  static void inject(MavenProject project, String version, boolean allowMain, String untilVersion) {
    Plugin compiler = project.getPlugin(COMPILER);
    if (compiler == null) {
      return;
    }
    File work = new File(project.getBuild().getDirectory(), "glassbox");
    String argument =
        "-Xplugin:GlassBox policy="
            + new File(work, "policy.json").toURI()
            + " access="
            + new File(work, "access/opened-main.json").toURI()
            + " access="
            + new File(work, "access/opened-test.json").toURI()
            + (allowMain ? " allowMain=true" : "")
            + (untilVersion == null
                ? ""
                : " version="
                    // The plug-in decodes only %XX, so a blank must not become "+".
                    + URLEncoder.encode(untilVersion, StandardCharsets.UTF_8).replace("+", "%20"))
            // The build extension switches it to scope=test for testCompile; it stays last.
            + " scope=main";
    // Maven has already merged the plugin-level configuration into every execution while building
    // the model, so the executions are changed; the plugin level only if there are none. Changing
    // both would pass the argument twice.
    // javac reads only the processor paths of an execution that has them and the class path of one
    // that has none, so each execution is decided on its own: the dependency is needed as soon as
    // one execution lacks paths.
    boolean classPathNeeded = false;
    if (compiler.getExecutions().isEmpty()) {
      classPathNeeded = !addTo(configuration(compiler), argument, version);
    }
    for (PluginExecution execution : compiler.getExecutions()) {
      classPathNeeded |= !addTo(configuration(execution), argument, version);
    }
    if (classPathNeeded) {
      Dependency dependency = new Dependency();
      dependency.setGroupId(GROUP);
      dependency.setArtifactId(ARTIFACT);
      dependency.setVersion(version);
      dependency.setScope("provided");
      project.getModel().addDependency(dependency);
    }
  }

  /** Adds the argument and, where processor paths are configured, the javac plugin to them. */
  private static boolean addTo(Xpp3Dom configuration, String argument, String version) {
    addArgument(configuration, argument);
    Xpp3Dom processorPaths = configuration.getChild("annotationProcessorPaths");
    if (processorPaths == null) {
      return false;
    }
    Xpp3Dom path = new Xpp3Dom("path");
    path.addChild(element("groupId", GROUP));
    path.addChild(element("artifactId", ARTIFACT));
    path.addChild(element("version", version));
    processorPaths.addChild(path);
    return true;
  }

  private static Xpp3Dom configuration(Plugin plugin) {
    if (plugin.getConfiguration() instanceof Xpp3Dom existing) {
      return existing;
    }
    Xpp3Dom created = new Xpp3Dom("configuration");
    plugin.setConfiguration(created);
    return created;
  }

  private static Xpp3Dom configuration(PluginExecution execution) {
    if (execution.getConfiguration() instanceof Xpp3Dom existing) {
      return existing;
    }
    Xpp3Dom created = new Xpp3Dom("configuration");
    execution.setConfiguration(created);
    return created;
  }

  private static void addArgument(Xpp3Dom configuration, String argument) {
    Xpp3Dom arguments = configuration.getChild("compilerArgs");
    if (arguments == null) {
      arguments = new Xpp3Dom("compilerArgs");
      configuration.addChild(arguments);
    }
    for (Xpp3Dom existing : arguments.getChildren()) {
      if (argument.equals(existing.getValue())) {
        return;
      }
    }
    arguments.addChild(element("arg", argument));
  }

  private static Xpp3Dom element(String name, String value) {
    Xpp3Dom element = new Xpp3Dom(name);
    element.setValue(value);
    return element;
  }
}
