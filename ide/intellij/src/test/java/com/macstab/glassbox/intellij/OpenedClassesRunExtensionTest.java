/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.intellij;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import com.intellij.execution.Executor;
import com.intellij.execution.RunConfigurationExtension;
import com.intellij.execution.application.ApplicationConfiguration;
import com.intellij.execution.configurations.ConfigurationFactory;
import com.intellij.execution.configurations.ConfigurationTypeBase;
import com.intellij.execution.configurations.JavaParameters;
import com.intellij.execution.configurations.RunConfiguration;
import com.intellij.execution.configurations.RunConfigurationBase;
import com.intellij.execution.configurations.RunProfileState;
import com.intellij.execution.runners.ExecutionEnvironment;
import com.intellij.notification.Notification;
import com.intellij.notification.Notifications;
import com.intellij.openapi.extensions.ExtensionPointName;
import com.intellij.openapi.externalSystem.ExternalSystemModulePropertyManager;
import com.intellij.openapi.options.SettingsEditor;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.util.io.FileUtil;
import com.intellij.openapi.vfs.LocalFileSystem;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.testFramework.PsiTestUtil;
import com.intellij.testFramework.fixtures.LightJavaCodeInsightFixtureTestCase;
import com.intellij.util.ui.EmptyIcon;
import com.macstab.glassbox.rules.SourceFingerprint;

/**
 * JUnit and TestNG runs of IntelliJ IDEA's own test runner get the opened classes of the last
 * Gradle or Maven build in front of the module output, or a GlassBox notification instead of a
 * blocked run when they are missing or older than the code.
 */
public class OpenedClassesRunExtensionTest extends LightJavaCodeInsightFixtureTestCase {

  private static final long BUILD = System.currentTimeMillis() - 60_000;
  private static final byte[] POLICY = "{\"format\":1}".getBytes(StandardCharsets.UTF_8);

  private Path project;
  private VirtualFile contentRoot;
  private VirtualFile sourceRoot;

  @Override
  protected void setUp() throws Exception {
    super.setUp();
    project = FileUtil.createTempDirectory("glassbox", "project").toPath().toRealPath();
    Files.writeString(project.resolve("build.gradle.kts"), "");
    Path source = project.resolve("src/main/java/a/Calc.java");
    Files.createDirectories(source.getParent());
    Files.writeString(source, "package a; class Calc {}");
    touch(source.getParent(), BUILD - 5_000);
    touch(source, BUILD - 5_000);
    touch(project.resolve("src/main/java"), BUILD - 5_000);
    contentRoot = LocalFileSystem.getInstance().refreshAndFindFileByNioFile(project);
    sourceRoot =
        LocalFileSystem.getInstance().refreshAndFindFileByNioFile(project.resolve("src/main/java"));
    PsiTestUtil.addContentRoot(getModule(), contentRoot);
    PsiTestUtil.addSourceRoot(getModule(), sourceRoot);
  }

  @Override
  protected void tearDown() throws Exception {
    try {
      PsiTestUtil.removeSourceRoot(getModule(), sourceRoot);
      PsiTestUtil.removeContentEntry(getModule(), contentRoot);
    } catch (Throwable e) {
      addSuppressedException(e);
    } finally {
      super.tearDown();
    }
  }

  public void testIsARunConfigurationExtension() {
    ExtensionPointName<RunConfigurationExtension> point =
        ExtensionPointName.create("com.intellij.runConfigurationExtension");

    assertTrue(
        point.getExtensionList().stream().anyMatch(OpenedClassesRunExtension.class::isInstance));
  }

  public void testTheOpenedClassesGoInFrontOfTheModuleOutput() throws Exception {
    Path opened = build();
    JavaParameters parameters = parameters(project.resolve("out/production/app"), annotation());

    OpenedClassesRunExtension.patch(getModule(), parameters);

    assertEquals(
        List.of(opened.toString(), project.resolve("out/production/app").toString(), annotation()),
        parameters.getClassPath().getPathList());
  }

  public void testMissingOpenedClassesShowAGlassBoxNotificationAndRunWithoutTheCopy() {
    JavaParameters parameters = parameters(project.resolve("out/production/app"), annotation());

    Notification notification = notify(parameters);

    assertEquals(
        List.of(project.resolve("out/production/app").toString(), annotation()),
        parameters.getClassPath().getPathList());
    assertTrue(notification.getContent(), notification.getContent().contains("are missing"));
    assertTrue(
        notification.getContent(), notification.getContent().contains("./gradlew glassboxClasses"));
  }

  public void testStaleOpenedClassesShowAGlassBoxNotificationAndRunWithoutTheCopy()
      throws Exception {
    build();
    Files.writeString(
        project.resolve("src/main/java/a/Calc.java"), "package a; class Calc { int x; }");
    JavaParameters parameters = parameters(project.resolve("out/production/app"), annotation());

    Notification notification = notify(parameters);

    assertEquals(
        List.of(project.resolve("out/production/app").toString(), annotation()),
        parameters.getClassPath().getPathList());
    assertTrue(
        notification.getContent(), notification.getContent().contains("are older than your code"));
  }

  public void testAModuleWithoutGlassBoxKeepsItsClasspath() throws Exception {
    JavaParameters parameters = parameters(project.resolve("out/production/app"));

    OpenedClassesRunExtension.patch(getModule(), parameters);

    assertEquals(
        List.of(project.resolve("out/production/app").toString()),
        parameters.getClassPath().getPathList());
  }

  public void testAModuleThatOnlyCompilesAgainstTheAnnotationIsPatched() throws Exception {
    myFixture.addClass("package com.macstab.glassbox; public @interface GlassBox {}");
    Path opened = build();
    JavaParameters parameters = parameters(project.resolve("out/production/app"));

    OpenedClassesRunExtension.patch(getModule(), parameters);

    assertEquals(
        List.of(opened.toString(), project.resolve("out/production/app").toString()),
        parameters.getClassPath().getPathList());
  }

  public void testOnlyTheModuleRunsOfIntelliJIdeasOwnTestRunnersAreExtended() {
    OpenedClassesRunExtension extension = new OpenedClassesRunExtension();

    assertTrue(extension.isApplicableFor(run("JUnit")));
    assertTrue(extension.isApplicableFor(run("TestNG")));
    assertFalse(extension.isApplicableFor(run("Application")));
    assertFalse(extension.isApplicableFor(new NotModuleBased(getProject(), factory("JUnit"))));
  }

  public void testARunOfTheModuleGetsTheOpenedClassesAndARunWithoutAModuleKeepsItsClasspath()
      throws Exception {
    Path opened = build();
    Run withModule = run("JUnit");
    withModule.setModule(getModule());
    JavaParameters patched = parameters(project.resolve("out/production/app"), annotation());
    JavaParameters untouched = parameters(project.resolve("out/production/app"), annotation());

    new OpenedClassesRunExtension().updateJavaParameters(withModule, patched, null);
    new OpenedClassesRunExtension().updateJavaParameters(run("JUnit"), untouched, null);

    assertEquals(
        List.of(opened.toString(), project.resolve("out/production/app").toString(), annotation()),
        patched.getClassPath().getPathList());
    assertEquals(
        List.of(project.resolve("out/production/app").toString(), annotation()),
        untouched.getClassPath().getPathList());
  }

  public void testAModuleWithoutAGradleOrMavenProjectOnDiskKeepsItsClasspath() {
    // Only the fixture's own in-memory root is left: no project directory to take copies from.
    PsiTestUtil.removeSourceRoot(getModule(), sourceRoot);
    PsiTestUtil.removeContentEntry(getModule(), contentRoot);
    try {
      JavaParameters parameters = parameters(project.resolve("out/production/app"), annotation());

      OpenedClassesRunExtension.patch(getModule(), parameters);

      assertNull(OpenedClassesRunExtension.projectDir(getModule()));
      assertEquals(
          List.of(project.resolve("out/production/app").toString(), annotation()),
          parameters.getClassPath().getPathList());
    } finally {
      PsiTestUtil.addContentRoot(getModule(), contentRoot);
      PsiTestUtil.addSourceRoot(getModule(), sourceRoot);
    }
  }

  public void testTheProjectAModuleWasImportedFromDecides() {
    ExternalSystemModulePropertyManager properties =
        ExternalSystemModulePropertyManager.getInstance(getModule());
    properties.setLinkedProjectPath(project.resolve("imported").toString());
    try {
      assertEquals(project.resolve("imported"), OpenedClassesRunExtension.projectDir(getModule()));
    } finally {
      properties.setLinkedProjectPath(null);
    }
  }

  private Run run(String typeId) {
    return new Run(getProject(), factory(typeId));
  }

  private static ConfigurationFactory factory(String typeId) {
    ConfigurationTypeBase type =
        new ConfigurationTypeBase(typeId, typeId, typeId, EmptyIcon.ICON_16) {};
    return new ConfigurationFactory(type) {
      @Override
      public String getId() {
        return typeId;
      }

      @Override
      public RunConfiguration createTemplateConfiguration(Project project) {
        return new Run(project, this);
      }
    };
  }

  /** A module-based run of the given configuration type. */
  private static final class Run extends ApplicationConfiguration {
    Run(Project project, ConfigurationFactory factory) {
      super("run", project, factory);
    }
  }

  /** A run that belongs to no module. */
  private static final class NotModuleBased extends RunConfigurationBase<Object> {
    NotModuleBased(Project project, ConfigurationFactory factory) {
      super(project, factory, "other");
    }

    @Override
    public SettingsEditor<? extends RunConfiguration> getConfigurationEditor() {
      throw new UnsupportedOperationException();
    }

    @Override
    public RunProfileState getState(Executor executor, ExecutionEnvironment environment) {
      throw new UnsupportedOperationException();
    }
  }

  /** The opened classes of a build, with a marker fingerprinting the main sources now. */
  private Path build() throws IOException {
    Path opened = project.resolve("build/glassbox/classes/main");
    Files.createDirectories(opened.resolve("a"));
    touch(Files.writeString(opened.resolve("a/Calc.class"), "class"), BUILD);
    Path workDir = project.resolve("build/glassbox");
    Files.write(workDir.resolve("policy.json"), POLICY);
    SourceFingerprint.Fingerprint fingerprint =
        SourceFingerprint.of(project, List.of(project.resolve("src/main/java")), POLICY);
    Files.writeString(
        workDir.resolve("opened-classes.location"),
        SourceFingerprint.write("build/glassbox/classes/main", fingerprint));
    return opened;
  }

  /** Runs {@code patch} and returns the GlassBox notification it showed. */
  private Notification notify(JavaParameters parameters) {
    AtomicReference<Notification> shown = new AtomicReference<>();
    getProject()
        .getMessageBus()
        .connect(getTestRootDisposable())
        .subscribe(
            Notifications.TOPIC,
            new Notifications() {
              @Override
              public void notify(Notification notification) {
                shown.compareAndSet(null, notification);
              }
            });
    OpenedClassesRunExtension.patch(getModule(), parameters);
    Notification notification = shown.get();
    assertNotNull("no GlassBox notification was shown", notification);
    return notification;
  }

  private static JavaParameters parameters(Object... entries) {
    JavaParameters parameters = new JavaParameters();
    for (Object entry : entries) {
      parameters.getClassPath().add(entry.toString());
    }
    return parameters;
  }

  private String annotation() {
    return project.resolve("lib/glassbox-annotation-1.0.0.jar").toString();
  }

  private static Path touch(Path path, long millis) throws IOException {
    Files.setLastModifiedTime(path, FileTime.fromMillis(millis));
    return path;
  }
}
