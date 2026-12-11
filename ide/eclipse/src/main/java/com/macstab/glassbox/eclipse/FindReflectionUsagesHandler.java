/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.eclipse;

import org.eclipse.core.commands.AbstractHandler;
import org.eclipse.core.commands.ExecutionEvent;
import org.eclipse.core.resources.ResourcesPlugin;
import org.eclipse.core.runtime.jobs.Job;
import org.eclipse.jface.dialogs.MessageDialog;
import org.eclipse.ui.IPageLayout;
import org.eclipse.ui.IWorkbenchWindow;
import org.eclipse.ui.PartInitException;
import org.eclipse.ui.handlers.HandlerUtil;
import org.jspecify.annotations.Nullable;

/**
 * GlassBox: Find Reflection Usages (Search menu, Quick Access): marks the reflective access in the
 * workspace's test code that GlassBox replaces with plain Java ({@link ReflectionMarkers}) and
 * shows the Problems view, where each marker's quick fix is the rewrite.
 */
public final class FindReflectionUsagesHandler extends AbstractHandler {

  /** Creates the handler; Eclipse instantiates it. */
  public FindReflectionUsagesHandler() {}

  @Override
  public @Nullable Object execute(ExecutionEvent event) {
    IWorkbenchWindow window = HandlerUtil.getActiveWorkbenchWindow(event);
    Job job =
        Job.create(
            "GlassBox: Find Reflection Usages",
            monitor -> {
              int found = ReflectionMarkers.find(monitor);
              if (window != null && !window.getShell().isDisposed()) {
                window.getShell().getDisplay().asyncExec(() -> show(window, found));
              }
            });
    job.setRule(ResourcesPlugin.getWorkspace().getRoot());
    job.setUser(true);
    job.schedule();
    return null;
  }

  private static void show(IWorkbenchWindow window, int found) {
    if (window.getShell().isDisposed() || window.getActivePage() == null) {
      return;
    }
    if (found == 0) {
      MessageDialog.openInformation(
          window.getShell(), "GlassBox", "No reflection in test code that GlassBox can replace.");
      return;
    }
    try {
      window.getActivePage().showView(IPageLayout.ID_PROBLEM_VIEW);
    } catch (PartInitException e) {
      // The markers are there; the view stays as it is.
    }
  }
}
