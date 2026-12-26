/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.intellij;

import com.intellij.analysis.AnalysisScope;
import com.intellij.codeInspection.InspectionManager;
import com.intellij.codeInspection.LocalInspectionEP;
import com.intellij.codeInspection.actions.RunInspectionIntention;
import com.intellij.codeInspection.ex.InspectionManagerEx;
import com.intellij.codeInspection.ex.InspectionToolWrapper;
import com.intellij.codeInspection.ex.LocalInspectionToolWrapper;
import com.intellij.ide.highlighter.JavaFileType;
import com.intellij.openapi.actionSystem.ActionUpdateThread;
import com.intellij.openapi.actionSystem.AnAction;
import com.intellij.openapi.actionSystem.AnActionEvent;
import com.intellij.openapi.project.Project;
import com.intellij.psi.search.GlobalSearchScope;

/**
 * GlassBox: Find Reflection Usages (Tools menu, Find Action): runs {@link ReflectionInspection}
 * over the project and opens the inspection results, where each problem offers the rewrite and the
 * fix for all of them. The inspection itself keeps to test code, as the build decides it.
 */
public final class FindReflectionUsagesAction extends AnAction {

  /** The action's id in {@code plugin.xml}. */
  static final String ID = "GlassBox.FindReflectionUsages";

  private static final String INSPECTION = "GlassBoxReflection";

  /** Creates the action; the platform instantiates it. */
  public FindReflectionUsagesAction() {}

  @Override
  public ActionUpdateThread getActionUpdateThread() {
    return ActionUpdateThread.BGT;
  }

  @Override
  public void update(AnActionEvent event) {
    event.getPresentation().setEnabledAndVisible(event.getProject() != null);
  }

  @Override
  public void actionPerformed(AnActionEvent event) {
    Project project = event.getProject();
    if (project == null) {
      return;
    }
    RunInspectionIntention.rerunInspection(
        tool(), (InspectionManagerEx) InspectionManager.getInstance(project), scope(project), null);
  }

  /** The reflection inspection, as {@code plugin.xml} registers it; enabled or not in a profile. */
  static InspectionToolWrapper<?, ?> tool() {
    for (LocalInspectionEP inspection : LocalInspectionEP.LOCAL_INSPECTION.getExtensionList()) {
      if (INSPECTION.equals(inspection.getShortName())) {
        return new LocalInspectionToolWrapper(inspection);
      }
    }
    throw new IllegalStateException("The inspection " + INSPECTION + " is not registered");
  }

  /**
   * The project's own Java files, without libraries and other file types. Main code stays in: the
   * inspection reports test code only, also test sources the build's policy names that the IDE does
   * not mark as test roots.
   */
  static AnalysisScope scope(Project project) {
    return new AnalysisScope(
        GlobalSearchScope.getScopeRestrictedByFileTypes(
            GlobalSearchScope.projectScope(project), JavaFileType.INSTANCE),
        project);
  }
}
