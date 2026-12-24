/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.maven;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.apache.maven.execution.MavenSession;
import org.apache.maven.model.Dependency;
import org.apache.maven.model.Plugin;
import org.apache.maven.model.PluginExecution;
import org.apache.maven.project.MavenProject;
import org.codehaus.plexus.util.xml.Xpp3Dom;
import org.junit.jupiter.api.Test;

class JavacPluginInjectorTest {

  private final MavenProject project = new MavenProject();
  private final Plugin compiler = new Plugin();

  JavacPluginInjectorTest() {
    compiler.setGroupId("org.apache.maven.plugins");
    compiler.setArtifactId("maven-compiler-plugin");
    project.getBuild().addPlugin(compiler);
  }

  @Test
  void aProjectWithoutTheCompilerPluginIsLeftAlone() {
    MavenProject other = new MavenProject();

    JavacPluginInjector.inject(other, "1.1.0", false, null);

    assertTrue(other.getModel().getDependencies().isEmpty());
  }

  @Test
  void everyExecutionGetsTheArgumentOnceAndTheDependencyIsProvided() {
    PluginExecution compile = execution("default-compile", null);
    PluginExecution testCompile = execution("default-testCompile", null);

    JavacPluginInjector.inject(project, "1.1.0", false, null);

    for (PluginExecution execution : List.of(compile, testCompile)) {
      List<String> args = compilerArgs(execution);
      assertEquals(1, args.size(), args.toString());
      assertTrue(args.get(0).startsWith("-Xplugin:GlassBox policy="), args.get(0));
      assertTrue(args.get(0).endsWith(" scope=main"), args.get(0));
      assertTrue(!args.get(0).contains("allowMain"), args.get(0));
    }
    Dependency dependency = onlyDependency();
    assertEquals("provided", dependency.getScope());
    assertEquals("com.macstab.glassbox", dependency.getGroupId());
    assertEquals("glassbox-javac", dependency.getArtifactId());
    assertEquals("1.1.0", dependency.getVersion());
  }

  @Test
  void allowMainIsPassedToThePlugin() {
    PluginExecution compile = execution("default-compile", null);

    JavacPluginInjector.inject(project, "1.1.0", true, null);

    assertTrue(
        compilerArgs(compile).get(0).contains(" allowMain=true "),
        compilerArgs(compile).toString());
  }

  @Test
  void theProjectVersionIsPassedOnlyWhenGivenAndEncoded() {
    PluginExecution compile = execution("default-compile", null);

    JavacPluginInjector.inject(project, "1.1.0", false, "2.0.0+b 5");

    String argument = compilerArgs(compile).get(0);
    assertTrue(argument.contains(" version=2.0.0%2Bb%205 "), argument);
    assertTrue(argument.endsWith(" scope=main"), argument);
  }

  @Test
  void withoutExecutionsThePluginLevelConfigurationIsChanged() {
    JavacPluginInjector.inject(project, "1.1.0", false, null);

    assertEquals(1, compilerArgs(compiler.getConfiguration()).size());
    assertNotNull(onlyDependency());
  }

  @Test
  void pluginLevelProcessorPathsWithoutExecutionsGetTheJavacPluginThereAndNoDependency() {
    compiler.setConfiguration(processorPaths());

    JavacPluginInjector.inject(project, "1.1.0", false, null);

    Xpp3Dom paths = ((Xpp3Dom) compiler.getConfiguration()).getChild("annotationProcessorPaths");
    assertEquals(
        List.of("glassbox-annotation", "glassbox-javac"),
        java.util.Arrays.stream(paths.getChildren())
            .map(path -> path.getChild("artifactId").getValue())
            .toList());
    assertEquals(1, compilerArgs(compiler.getConfiguration()).size());
    assertTrue(project.getModel().getDependencies().isEmpty());
  }

  @Test
  void anExecutionWithProcessorPathsGetsTheJavacPluginThereAndNoDependency() {
    PluginExecution compile = execution("default-compile", processorPaths());
    PluginExecution testCompile = execution("default-testCompile", processorPaths());

    JavacPluginInjector.inject(project, "1.1.0", false, null);

    assertEquals(List.of("glassbox-annotation", "glassbox-javac"), pathArtifacts(compile));
    assertEquals(List.of("glassbox-annotation", "glassbox-javac"), pathArtifacts(testCompile));
    assertTrue(project.getModel().getDependencies().isEmpty());
  }

  @Test
  void processorPathsOnOneExecutionOnlyStillNeedTheDependencyForTheOther() {
    // The reviewer's case: paths on default-compile, none on default-testCompile, which javac then
    // resolves from the class path: it needs the provided dependency, or "plug-in not found".
    PluginExecution compile = execution("default-compile", processorPaths());
    PluginExecution testCompile = execution("default-testCompile", null);

    JavacPluginInjector.inject(project, "1.1.0", false, null);

    assertEquals(List.of("glassbox-annotation", "glassbox-javac"), pathArtifacts(compile));
    assertEquals(List.of(), pathArtifacts(testCompile));
    assertEquals(1, compilerArgs(testCompile).size());
    assertEquals("glassbox-javac", onlyDependency().getArtifactId());
  }

  @Test
  void theReverseOrderNeedsTheDependencyToo() {
    execution("default-compile", null);
    PluginExecution testCompile = execution("default-testCompile", processorPaths());

    JavacPluginInjector.inject(project, "1.1.0", false, null);

    assertEquals(List.of("glassbox-annotation", "glassbox-javac"), pathArtifacts(testCompile));
    assertEquals("glassbox-javac", onlyDependency().getArtifactId());
  }

  private Dependency onlyDependency() {
    List<Dependency> dependencies = project.getModel().getDependencies();
    assertEquals(1, dependencies.size(), dependencies.toString());
    return dependencies.get(0);
  }

  private PluginExecution execution(String id, Xpp3Dom configuration) {
    PluginExecution execution = new PluginExecution();
    execution.setId(id);
    execution.setConfiguration(configuration);
    compiler.addExecution(execution);
    return execution;
  }

  @Test
  void javacIsNoOtherCompilerWhetherDefaultOrNamed() {
    MavenSession session = GlassBoxExtensionTest.session(project);
    assertEquals(List.of(), JavacPluginInjector.otherCompilers(session, new MavenProject()));
    assertEquals(List.of(), JavacPluginInjector.otherCompilers(session, project));
    compiler.setConfiguration(compilerId("javac"));
    assertEquals(List.of(), JavacPluginInjector.otherCompilers(session, project));
  }

  @Test
  void theCompilerIdComesFromTheExecutionThenThePluginThenTheProperty() {
    MavenSession session = GlassBoxExtensionTest.session(project);
    session.getUserProperties().setProperty("maven.compiler.compilerId", "eclipse");
    assertEquals(List.of("eclipse"), JavacPluginInjector.otherCompilers(session, project));

    compiler.setConfiguration(compilerId("javac"));
    assertEquals(List.of(), JavacPluginInjector.otherCompilers(session, project));

    execution("default-compile", compilerId("eclipse"));
    execution("default-testCompile", null);
    execution("ajc-compile", compilerId("aspectj"));
    execution("other-compile", compilerId("eclipse"));
    assertEquals(
        List.of("eclipse", "aspectj"), JavacPluginInjector.otherCompilers(session, project));
  }

  private static Xpp3Dom compilerId(String id) {
    Xpp3Dom configuration = new Xpp3Dom("configuration");
    Xpp3Dom child = new Xpp3Dom("compilerId");
    child.setValue(id);
    configuration.addChild(child);
    return configuration;
  }

  private static Xpp3Dom processorPaths() {
    Xpp3Dom configuration = new Xpp3Dom("configuration");
    Xpp3Dom paths = new Xpp3Dom("annotationProcessorPaths");
    Xpp3Dom path = new Xpp3Dom("path");
    Xpp3Dom artifact = new Xpp3Dom("artifactId");
    artifact.setValue("glassbox-annotation");
    path.addChild(artifact);
    paths.addChild(path);
    configuration.addChild(paths);
    return configuration;
  }

  private static List<String> compilerArgs(PluginExecution execution) {
    return compilerArgs(execution.getConfiguration());
  }

  private static List<String> compilerArgs(Object configuration) {
    Xpp3Dom args = ((Xpp3Dom) configuration).getChild("compilerArgs");
    assertNotNull(args);
    return java.util.Arrays.stream(args.getChildren()).map(Xpp3Dom::getValue).toList();
  }

  private static List<String> pathArtifacts(PluginExecution execution) {
    Xpp3Dom paths = ((Xpp3Dom) execution.getConfiguration()).getChild("annotationProcessorPaths");
    if (paths == null) {
      return List.of();
    }
    return java.util.Arrays.stream(paths.getChildren())
        .map(path -> path.getChild("artifactId").getValue())
        .toList();
  }
}
