/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.gradle.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.lang.reflect.Proxy;
import java.util.List;

import org.gradle.api.GradleException;
import org.gradle.api.Project;
import org.gradle.api.Task;
import org.gradle.api.file.FileCollection;
import org.gradle.api.plugins.JavaPluginExtension;
import org.gradle.api.tasks.compile.GroovyCompile;
import org.gradle.api.tasks.compile.JavaCompile;
import org.gradle.jvm.toolchain.JavaCompiler;
import org.gradle.jvm.toolchain.JavaInstallationMetadata;
import org.gradle.jvm.toolchain.JavaLanguageVersion;
import org.gradle.testfixtures.ProjectBuilder;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.macstab.glassbox.javac.GlassBoxPlugin;

/** The wiring {@link SuiteWiring} gives compile tasks, on a project with the plugin applied. */
class SuiteWiringTaskTest {

  private Project project;

  @BeforeEach
  void project() {
    project = ProjectBuilder.builder().build();
    project.getPluginManager().apply("groovy");
    project.getPluginManager().apply("com.macstab.glassbox");
  }

  private static boolean hasJavacPlugin(JavaCompile task) {
    return task.getOptions().getCompilerArgumentProviders().stream()
        .anyMatch(JavacPluginArguments.class::isInstance);
  }

  private static List<String> dependencies(Task task) {
    return task.getTaskDependencies().getDependencies(task).stream().map(Task::getName).toList();
  }

  @Test
  void aJavaCompileTaskOfNoSourceSetGetsNoJavacPlugin() {
    JavaCompile custom = project.getTasks().register("compileExtra", JavaCompile.class).get();
    JavaCompile test = (JavaCompile) project.getTasks().getByName("compileTestJava");

    assertThat(hasJavacPlugin(custom)).isFalse();
    assertThat(custom.getOptions().getAnnotationProcessorPath()).isNull();
    assertThat(hasJavacPlugin(test)).isTrue();
  }

  @Test
  void aGroovyCompileTaskOfNoSourceSetOrOfASourceSetThatIsNoSuiteNeedsNoGlassBoxTask() {
    GroovyCompile custom = project.getTasks().register("compileScripts", GroovyCompile.class).get();
    project.getExtensions().getByType(JavaPluginExtension.class).getSourceSets().create("fixtures");
    Task fixtures = project.getTasks().getByName("compileFixturesGroovy");
    Task suite = project.getTasks().getByName("compileTestGroovy");

    assertThat(dependencies(custom)).noneMatch(name -> name.startsWith("glassbox"));
    assertThat(dependencies(fixtures)).noneMatch(name -> name.startsWith("glassbox"));
    assertThat(dependencies(suite)).contains("glassboxClasses", "glassboxLibrariesTest");
  }

  @Test
  void aCompileTaskWhoseProcessorPathWasClearedFailsWithAGlassBoxMessage() {
    JavaCompile task = (JavaCompile) project.getTasks().getByName("compileTestJava");
    FileCollection plugin = project.files(SuiteWiring.location(GlassBoxPlugin.class));
    task.getOptions().setAnnotationProcessorPath(null);

    assertThatThrownBy(() ->
            new SuiteWiring.RequireJavacPlugin(plugin, project.provider(() -> true)).execute(task))
        .isInstanceOf(GradleException.class)
        .hasMessageStartingWith(
            "GlassBox: the annotation processor path of compileTestJava does not contain the"
                + " GlassBox javac plugin");
  }

  @Test
  void aCompileTaskWithTheJavacPluginDisabledNeedsNoProcessorPath() {
    JavaCompile task = (JavaCompile) project.getTasks().getByName("compileTestJava");
    FileCollection plugin = project.files(SuiteWiring.location(GlassBoxPlugin.class));
    task.getOptions().setAnnotationProcessorPath(null);

    assertThatCode(() ->
            new SuiteWiring.RequireJavacPlugin(plugin, project.provider(() -> false)).execute(task))
        .doesNotThrowAnyException();
  }

  @Test
  void aCompileTaskWhoseProcessorPathKeptTheJavacPluginPasses() {
    JavaCompile task = (JavaCompile) project.getTasks().getByName("compileTestJava");
    FileCollection plugin = project.files(SuiteWiring.location(GlassBoxPlugin.class));

    assertThat(task.getOptions().getAnnotationProcessorPath().getFiles())
        .containsAll(plugin.getFiles());
    assertThatCode(() ->
            new SuiteWiring.RequireJavacPlugin(plugin, project.provider(() -> true)).execute(task))
        .doesNotThrowAnyException();
  }

  @Test
  void aCompileTaskOnAToolchainBelowJdk17FailsWithAGlassBoxMessageNamingTheTask() {
    JavaCompile task = (JavaCompile) project.getTasks().getByName("compileTestJava");
    FileCollection plugin = project.files(SuiteWiring.location(GlassBoxPlugin.class));
    task.getJavaCompiler().set(project.provider(() -> compilerOf(16)));

    assertThatThrownBy(() ->
            new SuiteWiring.RequireJavacPlugin(plugin, project.provider(() -> true)).execute(task))
        .isInstanceOf(GradleException.class)
        .hasMessageStartingWith("GlassBox: compileTestJava compiles with JDK 16")
        .hasMessageContaining("JDK 17")
        .hasMessageContaining("options.release")
        .hasMessageContaining("javacPlugin = false");
  }

  @Test
  void aCompileTaskOnAToolchainBelowJdk17NeedsNoJdk17WithTheJavacPluginDisabled() {
    JavaCompile task = (JavaCompile) project.getTasks().getByName("compileTestJava");
    FileCollection plugin = project.files(SuiteWiring.location(GlassBoxPlugin.class));
    task.getJavaCompiler().set(project.provider(() -> compilerOf(11)));

    assertThatCode(() ->
            new SuiteWiring.RequireJavacPlugin(plugin, project.provider(() -> false)).execute(task))
        .doesNotThrowAnyException();
  }

  @Test
  void aCompileTaskOnAJdk17ToolchainPasses() {
    JavaCompile task = (JavaCompile) project.getTasks().getByName("compileTestJava");
    FileCollection plugin = project.files(SuiteWiring.location(GlassBoxPlugin.class));
    task.getJavaCompiler().set(project.provider(() -> compilerOf(17)));

    assertThatCode(() ->
            new SuiteWiring.RequireJavacPlugin(plugin, project.provider(() -> true)).execute(task))
        .doesNotThrowAnyException();
  }

  private static JavaCompiler compilerOf(int feature) {
    JavaInstallationMetadata metadata =
        (JavaInstallationMetadata)
            Proxy.newProxyInstance(
                JavaInstallationMetadata.class.getClassLoader(),
                new Class<?>[] {JavaInstallationMetadata.class},
                (proxy, method, arguments) -> JavaLanguageVersion.of(feature));
    return (JavaCompiler)
        Proxy.newProxyInstance(
            JavaCompiler.class.getClassLoader(),
            new Class<?>[] {JavaCompiler.class},
            (proxy, method, arguments) -> metadata);
  }

  @Test
  void aClassWithoutACodeSourceCannotBeLocated() {
    assertThatThrownBy(() -> SuiteWiring.location(String.class))
        .isInstanceOf(GradleException.class)
        .hasMessage("GlassBox: cannot locate the classes of java.lang.String");
  }

  @Test
  void theJavacPluginIsLocatedWhereItsClassesAre() {
    assertThat(SuiteWiring.location(GlassBoxPlugin.class)).exists();
  }
}
