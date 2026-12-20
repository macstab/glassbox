/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.intellij;

import java.awt.Component;
import java.io.OutputStream;
import java.lang.reflect.Proxy;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.function.Consumer;
import java.util.function.Predicate;
import java.util.jar.JarOutputStream;
import java.util.jar.Manifest;

import com.intellij.notification.Notification;
import com.intellij.notification.NotificationGroupManager;
import com.intellij.notification.Notifications;
import com.intellij.openapi.actionSystem.AnAction;
import com.intellij.openapi.actionSystem.impl.SimpleDataContext;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.compiler.CompileContext;
import com.intellij.openapi.compiler.CompilerMessage;
import com.intellij.openapi.module.Module;
import com.intellij.openapi.options.Configurable;
import com.intellij.openapi.options.ConfigurableGroup;
import com.intellij.openapi.options.ShowSettingsUtil;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.roots.LibraryOrderEntry;
import com.intellij.openapi.roots.ModuleRootManager;
import com.intellij.openapi.roots.OrderEntry;
import com.intellij.openapi.util.io.FileUtil;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.testFramework.PsiTestUtil;
import com.intellij.testFramework.ServiceContainerUtil;

/**
 * A failed build of IntelliJ IDEA's own compiler with errors in the tests of a GlassBox module
 * explains why and where to hand the build to Gradle or Maven.
 */
public class NativeBuildNoticeTest extends GlassBoxTestCase {

  private static final String ANNOTATIONS = "glassbox-annotation";

  @Override
  protected void tearDown() throws Exception {
    try {
      for (OrderEntry entry : ModuleRootManager.getInstance(getModule()).getOrderEntries()) {
        if (entry instanceof LibraryOrderEntry library
            && ANNOTATIONS.equals(library.getLibraryName())
            && library.getLibrary() != null) {
          PsiTestUtil.removeLibrary(getModule(), library.getLibrary());
        }
      }
    } catch (Throwable e) {
      addSuppressedException(e);
    } finally {
      super.tearDown();
    }
  }

  public void testErrorsInTestsOfAGlassBoxModuleAreExplained() throws Exception {
    addAnnotationJar();
    VirtualFile test =
        myFixture.addFileToProject("test/a/CalcTest.java", "class CalcTest {}").getVirtualFile();

    assertTrue(NativeBuildNotice.inGlassBoxTests(getProject(), List.of(test)));
  }

  public void testErrorsInMainCodeAreNotExplained() throws Exception {
    addAnnotationJar();
    VirtualFile main = myFixture.addFileToProject("a/Calc.java", "class Calc {}").getVirtualFile();
    VirtualFile outside = new com.intellij.testFramework.LightVirtualFile("Outside.java");

    assertFalse(NativeBuildNotice.inGlassBoxTests(getProject(), List.of(main, outside)));
  }

  public void testErrorsInTestsWithoutGlassBoxAreNotExplained() {
    VirtualFile test =
        myFixture.addFileToProject("test/a/CalcTest.java", "class CalcTest {}").getVirtualFile();

    assertFalse(NativeBuildNotice.inGlassBoxTests(getProject(), List.of(test)));
  }

  public void testEachModuleIsCheckedOnceHoweverManyFilesFailed() {
    List<VirtualFile> tests =
        List.of(
            myFixture.addFileToProject("test/a/ATest.java", "class ATest {}").getVirtualFile(),
            myFixture.addFileToProject("test/a/BTest.java", "class BTest {}").getVirtualFile(),
            myFixture.addFileToProject("test/a/CTest.java", "class CTest {}").getVirtualFile());
    List<Module> checked = new ArrayList<>();

    boolean explained =
        NativeBuildNotice.inGlassBoxTests(
            getProject(),
            tests,
            module -> {
              checked.add(module);
              return false;
            });

    assertFalse(explained);
    assertEquals(List.of(getModule()), checked);
  }

  public void testTheNotificationGroupIsRegistered() {
    assertNotNull(
        NotificationGroupManager.getInstance().getNotificationGroup(NativeBuildNotice.GROUP));
  }

  public void testAFailedBuildOfTheTestsShowsTheNoticeOnceUntilItIsClosed() throws Exception {
    addAnnotationJar();
    VirtualFile test =
        myFixture.addFileToProject("test/a/CalcTest.java", "class CalcTest {}").getVirtualFile();
    VirtualFile main = myFixture.addFileToProject("a/Calc.java", "class Calc {}").getVirtualFile();
    List<Notification> shown = new ArrayList<>();
    getProject()
        .getMessageBus()
        .connect(getTestRootDisposable())
        .subscribe(
            Notifications.TOPIC,
            new Notifications() {
              @Override
              public void notify(Notification notification) {
                shown.add(notification);
              }
            });
    NativeBuildNotice notice = new NativeBuildNotice(getProject());

    notice.compilationFinished(false, 0, 0, context(test));
    notice.compilationFinished(false, 1, 0, context(main, null));
    assertEquals(List.of(), shown);

    notice.compilationFinished(false, 1, 0, context(test));
    notice.compilationFinished(false, 1, 0, context(test));
    assertEquals(1, shown.size());
    assertEquals(NativeBuildNotice.TITLE, shown.get(0).getTitle());

    shown.get(0).expire();
    notice.compilationFinished(false, 1, 0, context(test));
    assertEquals(2, shown.size());
  }

  public void testTheNoticeOpensTheBuildToolsSettings() throws Exception {
    addAnnotationJar();
    VirtualFile test =
        myFixture.addFileToProject("test/a/CalcTest.java", "class CalcTest {}").getVirtualFile();
    List<Notification> shown = new ArrayList<>();
    getProject()
        .getMessageBus()
        .connect(getTestRootDisposable())
        .subscribe(
            Notifications.TOPIC,
            new Notifications() {
              @Override
              public void notify(Notification notification) {
                shown.add(notification);
              }
            });
    RecordingSettings settings = new RecordingSettings();
    ServiceContainerUtil.replaceService(
        ApplicationManager.getApplication(),
        ShowSettingsUtil.class,
        settings,
        getTestRootDisposable());
    new NativeBuildNotice(getProject()).compilationFinished(false, 1, 0, context(test));
    Notification notification = shown.get(0);
    AnAction open = notification.getActions().get(0);

    Notification.fire(
        notification, open, SimpleDataContext.getSimpleContext(Notification.KEY, notification));

    assertEquals("Open Build Tools settings", open.getTemplateText());
    assertEquals(List.of("Build Tools"), settings.opened);
    assertTrue(notification.isExpired());
  }

  /** A finished build whose errors are in {@code files}; a {@code null} is a message of no file. */
  private static CompileContext context(VirtualFile... files) {
    CompilerMessage[] messages =
        Arrays.stream(files)
            .map(file -> proxy(CompilerMessage.class, "getVirtualFile", file))
            .toArray(CompilerMessage[]::new);
    return proxy(CompileContext.class, "getMessages", messages);
  }

  private static <T> T proxy(Class<T> type, String method, Object result) {
    return type.cast(
        Proxy.newProxyInstance(
            type.getClassLoader(),
            new Class<?>[] {type},
            (instance, called, args) -> {
              if (called.getName().equals(method)) {
                return result;
              }
              throw new UnsupportedOperationException(called.getName());
            }));
  }

  /** Records the settings pages opened instead of showing them. */
  private static final class RecordingSettings extends ShowSettingsUtil {
    final List<String> opened = new ArrayList<>();

    @Override
    public void showSettingsDialog(Project project, String nameToSelect) {
      opened.add(nameToSelect);
    }

    @Override
    public void showSettingsDialog(Project project, ConfigurableGroup... groups) {}

    @Override
    public <T extends Configurable> void showSettingsDialog(Project project, Class<T> type) {}

    @Override
    public void showSettingsDialog(Project project, Configurable toSelect) {}

    @Override
    public <T extends Configurable> void showSettingsDialog(
        Project project, Class<T> type, Consumer<? super T> additionalConfiguration) {}

    @Override
    public void showSettingsDialog(
        Project project,
        Predicate<? super Configurable> predicate,
        Consumer<? super Configurable> additionalConfiguration) {}

    @Override
    public Object showSettingsDialog(
        Project project,
        List<? extends ConfigurableGroup> groups,
        kotlin.coroutines.Continuation<? super kotlin.Unit> continuation) {
      return kotlin.Unit.INSTANCE;
    }

    @Override
    public boolean editConfigurable(Project project, Configurable configurable) {
      return false;
    }

    @Override
    public boolean editConfigurable(Project project, Configurable configurable, Runnable advance) {
      return false;
    }

    @Override
    public <T extends Configurable> boolean editConfigurable(
        Project project, T configurable, Consumer<? super T> advance) {
      return false;
    }

    @Override
    public boolean editConfigurable(Component parent, Configurable configurable) {
      return false;
    }

    @Override
    public boolean editConfigurable(Component parent, String id) {
      return false;
    }

    @Override
    public boolean editConfigurable(Component parent, String id, Runnable advance) {
      return false;
    }

    @Override
    public boolean editConfigurable(Component parent, Configurable configurable, Runnable advance) {
      return false;
    }

    @Override
    public boolean editConfigurable(Project project, String id, Configurable configurable) {
      return false;
    }

    @Override
    public boolean editConfigurable(
        Project project, String id, Configurable configurable, boolean showApplyButton) {
      return false;
    }

    @Override
    public boolean editConfigurable(Component parent, String id, Configurable configurable) {
      return false;
    }

    @Override
    public void closeSettings(Project project, Component component) {}
  }

  private void addAnnotationJar() throws Exception {
    Path dir = FileUtil.createTempDirectory("glassbox", "lib").toPath().toRealPath();
    Path jar = dir.resolve("glassbox-annotation-1.0.0.jar");
    // An empty jar: only its name tells that the module uses GlassBox.
    try (OutputStream out = Files.newOutputStream(jar)) {
      new JarOutputStream(out, new Manifest()).close();
    }
    PsiTestUtil.addLibrary(getModule(), ANNOTATIONS, dir.toString(), jar.getFileName().toString());
  }
}
