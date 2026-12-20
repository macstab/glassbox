/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.intellij;

import java.util.Arrays;
import java.util.List;

import com.intellij.analysis.AnalysisScope;
import com.intellij.codeInspection.CommonProblemDescriptor;
import com.intellij.codeInspection.InspectionManager;
import com.intellij.codeInspection.ProblemDescriptor;
import com.intellij.codeInspection.QuickFix;
import com.intellij.codeInspection.ex.GlobalInspectionContextImpl;
import com.intellij.codeInspection.ex.InspectionManagerEx;
import com.intellij.codeInspection.ex.InspectionToolWrapper;
import com.intellij.openapi.actionSystem.ActionManager;
import com.intellij.openapi.actionSystem.AnAction;
import com.intellij.openapi.actionSystem.DefaultActionGroup;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.psi.JavaPsiFacade;
import com.intellij.psi.search.GlobalSearchScope;
import com.intellij.testFramework.InspectionTestUtil;
import com.intellij.testFramework.InspectionsKt;
import com.intellij.testFramework.fixtures.impl.GlobalInspectionContextForTests;

/** GlassBox: Find Reflection Usages starts the reflection inspection over the project. */
public class FindReflectionUsagesActionTest extends GlassBoxTestCase {

  private static final String REFLECTION =
      """
      package com.acme;
      import org.springframework.test.util.ReflectionTestUtils;
      class %s {
        void test(Calc calc) {
          ReflectionTestUtils.setField(calc, "state", 3);
        }
      }
      """;

  @Override
  protected void setUp() throws Exception {
    super.setUp();
    myFixture.addClass(
        """
        package org.springframework.test.util;
        public abstract class ReflectionTestUtils {
          public static void setField(Object target, String name, Object value) {}
        }
        """);
    myFixture.addClass("package com.acme; public class Calc { private int state; }");
  }

  public void testIsAGlassBoxActionOfTheToolsMenu() {
    AnAction action = ActionManager.getInstance().getAction(FindReflectionUsagesAction.ID);

    assertInstanceOf(action, FindReflectionUsagesAction.class);
    assertEquals("GlassBox: Find Reflection Usages", action.getTemplateText());
    DefaultActionGroup tools =
        (DefaultActionGroup) ActionManager.getInstance().getAction("ToolsMenu");
    assertTrue(
        Arrays.stream(tools.getChildActionsOrStubs())
            .map(ActionManager.getInstance()::getId)
            .anyMatch(FindReflectionUsagesAction.ID::equals));
  }

  public void testTheActionRunsTheInspectionOverTheProject() {
    myFixture.addFileToProject("test/com/acme/CalcTest.java", REFLECTION.formatted("CalcTest"));
    InspectionManagerEx manager = (InspectionManagerEx) InspectionManager.getInstance(getProject());

    // Tests skip the initialization of a new profile's tools unless asked; the IDE always does it.
    InspectionsKt.runInInitMode(() -> {
      myFixture.testAction(ActionManager.getInstance().getAction(FindReflectionUsagesAction.ID));
      return null;
    });

    // The results of a run of this one inspection, as Run Inspection by Name shows them.
    GlobalInspectionContextImpl context = manager.getRunningContexts().iterator().next();
    assertEquals("GlassBoxReflection", context.getCurrentProfile().getSingleTool());
  }

  public void testTheScopeIsTheProjectsOwnJavaFilesOnly() {
    VirtualFile test =
        myFixture
            .addFileToProject("test/com/acme/CalcTest.java", REFLECTION.formatted("CalcTest"))
            .getVirtualFile();
    VirtualFile main =
        myFixture
            .addFileToProject("com/acme/Main.java", REFLECTION.formatted("Main"))
            .getVirtualFile();
    VirtualFile notes = myFixture.addFileToProject("notes.md", "# Notes").getVirtualFile();
    VirtualFile data = myFixture.addFileToProject("data.xml", "<data/>").getVirtualFile();
    VirtualFile library =
        JavaPsiFacade.getInstance(getProject())
            .findClass("java.lang.String", GlobalSearchScope.allScope(getProject()))
            .getContainingFile()
            .getVirtualFile();

    AnalysisScope scope = FindReflectionUsagesAction.scope(getProject());

    // Main code stays in: the inspection decides test code, also by the policy's test roots.
    assertTrue(scope.contains(test));
    assertTrue(scope.contains(main));
    assertFalse(scope.contains(notes));
    assertFalse(scope.contains(data));
    assertFalse(scope.contains(library));
  }

  public void testListsTheReflectionOfTheTestCodeWithTheRewrite() {
    myFixture.addFileToProject("test/com/acme/CalcTest.java", REFLECTION.formatted("CalcTest"));
    myFixture.addFileToProject("com/acme/Main.java", REFLECTION.formatted("Main"));
    InspectionToolWrapper<?, ?> tool = FindReflectionUsagesAction.tool();
    AnalysisScope scope = FindReflectionUsagesAction.scope(getProject());
    GlobalInspectionContextForTests context =
        InspectionsKt.createGlobalContextForTool(scope, getProject(), List.of(tool));

    InspectionTestUtil.runTool(tool, scope, context);

    List<CommonProblemDescriptor> problems =
        List.copyOf(context.getPresentation(tool).getProblemDescriptors());
    assertEquals(1, problems.size());
    ProblemDescriptor problem = (ProblemDescriptor) problems.get(0);
    assertEquals("CalcTest.java", problem.getPsiElement().getContainingFile().getName());
    assertEquals(
        "Reflective access to 'Calc.state'; GlassBox turns it into plain Java that the compiler"
            + " checks",
        problem.getDescriptionTemplate());
    QuickFix<?>[] fixes = problem.getFixes();
    assertEquals(1, fixes.length);
    assertEquals("GlassBox: replace reflection with direct access", fixes[0].getFamilyName());
  }

  public void testWithoutAProjectTheActionIsHiddenAndDoesNothing() {
    AnAction action = ActionManager.getInstance().getAction(FindReflectionUsagesAction.ID);
    var event =
        com.intellij.testFramework.TestActionEvent.createTestEvent(
            action, com.intellij.openapi.actionSystem.DataContext.EMPTY_CONTEXT);
    var withProject =
        com.intellij.testFramework.TestActionEvent.createTestEvent(
            action,
            com.intellij.openapi.actionSystem.impl.SimpleDataContext.getProjectContext(
                getProject()));

    InspectionManagerEx manager = (InspectionManagerEx) InspectionManager.getInstance(getProject());
    var running = List.copyOf(manager.getRunningContexts());

    action.update(event);
    action.update(withProject);
    action.actionPerformed(event);

    assertFalse(event.getPresentation().isEnabledAndVisible());
    assertTrue(withProject.getPresentation().isEnabledAndVisible());
    assertEquals(running, List.copyOf(manager.getRunningContexts()));
  }

  public void testAMissingInspectionIsAnError() {
    com.intellij.testFramework.ExtensionTestUtil.maskExtensions(
        com.intellij.codeInspection.LocalInspectionEP.LOCAL_INSPECTION,
        List.of(),
        getTestRootDisposable());

    assertThrows(
        IllegalStateException.class,
        "The inspection GlassBoxReflection is not registered",
        FindReflectionUsagesAction::tool);
  }
}
