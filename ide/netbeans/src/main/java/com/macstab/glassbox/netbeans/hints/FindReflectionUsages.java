/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.netbeans.hints;

import java.awt.event.ActionEvent;
import java.awt.event.ActionListener;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

import org.netbeans.api.progress.ProgressHandle;
import org.netbeans.api.project.Project;
import org.netbeans.api.project.ui.OpenProjects;
import org.openide.awt.ActionID;
import org.openide.awt.ActionReference;
import org.openide.awt.ActionRegistration;
import org.openide.cookies.LineCookie;
import org.openide.filesystems.FileObject;
import org.openide.filesystems.FileUtil;
import org.openide.loaders.DataObject;
import org.openide.loaders.DataObjectNotFoundException;
import org.openide.text.Line;
import org.openide.util.RequestProcessor;
import org.openide.windows.IOProvider;
import org.openide.windows.InputOutput;
import org.openide.windows.OutputEvent;
import org.openide.windows.OutputListener;
import org.openide.windows.OutputWriter;

/**
 * GlassBox: Find Reflection Usages (Source menu): lists the reflective access in the test code of
 * the open projects that GlassBox replaces with plain Java ({@link ReflectionUsageSearch}) in the
 * Output window; a click opens the place, where the hint offers the rewrite.
 */
@ActionID(category = "Source", id = "com.macstab.glassbox.netbeans.hints.FindReflectionUsages")
@ActionRegistration(displayName = "GlassBox: Find Reflection Usages")
@ActionReference(path = "Menu/Source", position = 9000, separatorBefore = 8990)
public final class FindReflectionUsages implements ActionListener {

  private static final String TITLE = "GlassBox: Reflection Usages";

  private static final RequestProcessor SEARCH = new RequestProcessor(TITLE);

  /** Creates the action; NetBeans instantiates it. */
  public FindReflectionUsages() {}

  @Override
  public void actionPerformed(ActionEvent event) {
    SEARCH.post(FindReflectionUsages::run);
  }

  /** Searches the open projects and lists what it found in the Output window. */
  static void run() {
    AtomicBoolean cancelled = new AtomicBoolean();
    ProgressHandle progress =
        ProgressHandle.createHandle(TITLE, () -> cancelled.compareAndSet(false, true));
    progress.start();
    progress.switchToIndeterminate();
    List<ReflectionUsageSearch.Found> found;
    try {
      found =
          search(
              List.of(OpenProjects.getDefault().getOpenProjects()),
              cancelled::get,
              file -> progress.progress(file.getNameExt()));
    } finally {
      progress.finish();
    }
    InputOutput io = IOProvider.getDefault().getIO(TITLE, false);
    io.select();
    try (OutputWriter out = io.getOut()) {
      print(found, out);
    } catch (IOException e) {
      // The Output window could not be reset; nothing more to show.
    }
  }

  /**
   * The reflective access in the test code of the projects and their subprojects that use GlassBox.
   *
   * @param projects the open projects
   * @param cancelled asked before each file
   * @param visiting told which file is searched next
   * @return the usages, project by project
   */
  static List<ReflectionUsageSearch.Found> search(
      Collection<? extends Project> projects,
      BooleanSupplier cancelled,
      Consumer<FileObject> visiting) {
    List<ReflectionUsageSearch.Found> found = new ArrayList<>();
    for (Project project : ReflectionUsageSearch.withSubprojects(projects)) {
      found.addAll(
          ReflectionUsageSearch.in(
              ReflectionUsageSearch.glassBoxRoots(project),
              StandaloneProject::new,
              cancelled,
              visiting));
    }
    return found;
  }

  /** Replaces the output with one line per usage, each opening its place when clicked. */
  static void print(List<ReflectionUsageSearch.Found> found, OutputWriter out) throws IOException {
    out.reset();
    if (found.isEmpty()) {
      out.println("No reflection in test code that GlassBox can replace.");
    }
    for (ReflectionUsageSearch.Found usage : found) {
      out.println(
          FileUtil.getFileDisplayName(usage.file()) + ":" + usage.line() + ": " + usage.message(),
          new OpenAt(usage));
    }
  }

  /** Opens a found place in the editor. */
  record OpenAt(ReflectionUsageSearch.Found usage) implements OutputListener {

    @Override
    public void outputLineAction(OutputEvent event) {
      try {
        LineCookie lines = DataObject.find(usage.file()).getLookup().lookup(LineCookie.class);
        if (lines != null) {
          lines
              .getLineSet()
              .getOriginal(usage.line() - 1)
              .show(Line.ShowOpenType.OPEN, Line.ShowVisibilityType.FOCUS);
        }
      } catch (DataObjectNotFoundException | IndexOutOfBoundsException e) {
        // The file is gone or shorter now; there is nothing to open.
      }
    }

    @Override
    public void outputLineSelected(OutputEvent event) {}

    @Override
    public void outputLineCleared(OutputEvent event) {}
  }
}
