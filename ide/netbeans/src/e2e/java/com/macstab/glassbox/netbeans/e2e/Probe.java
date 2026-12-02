/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.netbeans.e2e;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;

import javax.tools.Diagnostic;

import org.netbeans.api.autoupdate.UpdateManager;
import org.netbeans.api.autoupdate.UpdateUnit;
import org.netbeans.api.editor.mimelookup.MimeLookup;
import org.netbeans.api.java.classpath.ClassPath;
import org.netbeans.api.java.platform.JavaPlatformManager;
import org.netbeans.api.java.source.ClasspathInfo;
import org.netbeans.api.java.source.JavaSource;
import org.netbeans.spi.editor.completion.CompletionProvider;
import org.netbeans.spi.java.classpath.support.ClassPathSupport;
import org.openide.LifecycleManager;
import org.openide.filesystems.FileObject;
import org.openide.filesystems.FileUtil;
import org.openide.modules.OnStart;
import org.openide.util.RequestProcessor;

/**
 * Compiles a test class in the running IDE, the way the editor does (JavaSource, nb-javac in
 * NetBeans' module class loader, the default Java platform), writes the errors to the file {@code
 * glassbox.e2e.out} and closes the IDE. Does nothing without {@code glassbox.e2e.project}.
 *
 * <p>The project has {@code src/test/java} with the test sources and {@code main-classes} with the
 * compiled main code; {@code glassbox.e2e.classpath} names the jars both need.
 */
@OnStart
public final class Probe implements Runnable {

  @Override
  public void run() {
    String project = System.getProperty("glassbox.e2e.project");
    String out = System.getProperty("glassbox.e2e.out");
    if (project == null || out == null) {
      return;
    }
    RequestProcessor.getDefault()
        .post(() -> {
          List<String> lines = new ArrayList<>();
          try {
            lines.addAll(compile(new File(project)));
            lines.add("DONE");
          } catch (Throwable e) {
            lines.add("FAILED " + e);
          }
          try {
            Files.write(new File(out).toPath(), lines, StandardCharsets.UTF_8);
          } catch (IOException e) {
            e.printStackTrace();
          } finally {
            LifecycleManager.getDefault().exit();
          }
        });
  }

  private static List<String> compile(File project) throws IOException {
    List<String> result = new ArrayList<>();
    result.add("agent " + System.getProperty("com.macstab.glassbox.javac.hooks"));
    // Tools > Plugins > Installed lists GlassBox as a plugin of its own with "Show Details";
    // without
    // it, NetBeans groups every plugin installed into the user directory as "User Installed
    // Plugins".
    for (UpdateUnit unit :
        UpdateManager.getDefault().getUpdateUnits(UpdateManager.TYPE.KIT_MODULE)) {
      if (unit.getCodeName().equals("com.macstab.glassbox.netbeans")
          && unit.getInstalled() != null) {
        result.add("plugin " + unit.getInstalled().getDisplayName());
      }
    }
    // GlassBox's completion is one of the Java editor's completion providers.
    for (CompletionProvider provider :
        MimeLookup.getLookup("text/x-java").lookupAll(CompletionProvider.class)) {
      if (provider.getClass().getName().startsWith("com.macstab.glassbox.")) {
        result.add("completion " + provider.getClass().getSimpleName());
      }
    }
    FileObject tests =
        FileUtil.toFileObject(FileUtil.normalizeFile(new File(project, "src/test/java")));
    List<FileObject> compile = new ArrayList<>();
    compile.add(FileUtil.toFileObject(FileUtil.normalizeFile(new File(project, "main-classes"))));
    for (String jar : System.getProperty("glassbox.e2e.classpath", "").split(File.pathSeparator)) {
      if (!jar.isEmpty()) {
        compile.add(
            FileUtil.getArchiveRoot(FileUtil.toFileObject(FileUtil.normalizeFile(new File(jar)))));
      }
    }
    // The default platform: creating it once failed in NetBeans on a non-String system property.
    ClassPath boot = JavaPlatformManager.getDefault().getDefaultPlatform().getBootstrapLibraries();
    ClasspathInfo info =
        ClasspathInfo.create(
            boot,
            ClassPathSupport.createClassPath(compile.toArray(FileObject[]::new)),
            ClassPathSupport.createClassPath(tests));
    List<FileObject> files = new ArrayList<>();
    collect(tests, files);
    for (FileObject file : files) {
      JavaSource.create(info, file)
          .runUserActionTask(
              controller -> {
                controller.toPhase(JavaSource.Phase.RESOLVED);
                for (Diagnostic<?> diagnostic : controller.getDiagnostics()) {
                  if (diagnostic.getKind() == Diagnostic.Kind.ERROR) {
                    result.add("error " + file.getNameExt() + ":" + diagnostic.getLineNumber());
                  }
                }
              },
              true);
    }
    return result;
  }

  private static void collect(FileObject file, List<FileObject> files) {
    if (file.isFolder()) {
      for (FileObject child : file.getChildren()) {
        collect(child, files);
      }
    } else if ("java".equals(file.getExt())) {
      files.add(file);
    }
  }
}
