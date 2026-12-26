/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.jdtls;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.when;

import java.net.URI;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.eclipse.core.resources.IFile;
import org.eclipse.core.resources.IWorkspace;
import org.eclipse.core.resources.IWorkspaceRoot;
import org.eclipse.core.resources.ResourcesPlugin;
import org.eclipse.core.runtime.IProgressMonitor;
import org.eclipse.jdt.core.ICompilationUnit;
import org.eclipse.jdt.core.IJavaModel;
import org.eclipse.jdt.core.IJavaProject;
import org.eclipse.jdt.core.IType;
import org.eclipse.jdt.core.JavaCore;
import org.eclipse.jdt.core.dom.CompilationUnit;
import org.eclipse.text.edits.InsertEdit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.MockedStatic;

import com.macstab.glassbox.jdt.fixes.DeclarationChecks;
import com.macstab.glassbox.jdt.fixes.DeclarationChecks.Problem;
import com.macstab.glassbox.jdt.fixes.GlassBoxCompletions;
import com.macstab.glassbox.jdt.fixes.GlassBoxFixes;
import com.macstab.glassbox.jdt.fixes.JavaModelProject;
import com.macstab.glassbox.jdt.fixes.ReflectionUsages;
import com.macstab.glassbox.rules.Policy;
import com.macstab.glassbox.rules.Severity;

/**
 * The commands of the handler against a workspace of mocks: the workspace and the Java model need a
 * running language server, so their entry points ({@code ResourcesPlugin}, {@code JavaCore}) and
 * the parts of the fixes library that need bindings are stubbed; what the handler makes of their
 * answers is real.
 */
class GlassBoxCommandHandlerCommandsTest {

  private static final String TEST_URI = uri("/work/app/src/test/java/a/CalcTest.java");
  private static final String MAIN_URI = uri("/work/app/src/main/java/a/Calc.java");
  private static final String OTHER_URI = uri("/work/app/src/main/java/a/Other.java");

  /**
   * A file URI as the client sends it on this platform: with the drive on Windows, which the
   * handler adds to every document URI before it asks the workspace.
   */
  private static String uri(String path) {
    return Path.of(path).toUri().toString();
  }

  private static final String TEST_SOURCE = "class CalcTest { int x; }";
  private static final String MAIN_SOURCE = "class Calc { int x; }";

  private final GlassBoxCommandHandler handler = new GlassBoxCommandHandler();
  private final IWorkspaceRoot root = mock(IWorkspaceRoot.class);
  private final Map<URI, IFile[]> files = new HashMap<>();
  private final Map<IJavaProject, List<ICompilationUnit>> testUnits = new HashMap<>();
  private final Map<String, List<ReflectionUsages.Usage>> usages = new HashMap<>();
  private final CompilationUnit ast = mock(CompilationUnit.class);

  private MockedStatic<ResourcesPlugin> resources;
  private MockedStatic<JavaCore> javaCore;
  private MockedStatic<JavaModelProject> model;
  private MockedStatic<GlassBoxFixes> fixes;
  private MockedStatic<GlassBoxCompletions> completions;
  private MockedStatic<ReflectionUsages> reflection;

  @BeforeEach
  void openWorkspace() {
    IWorkspace workspace = mock(IWorkspace.class);
    when(workspace.getRoot()).thenReturn(root);
    when(root.findFilesForLocationURI(any()))
        .thenAnswer(call -> files.getOrDefault(call.<URI>getArgument(0), new IFile[0]));
    resources = mockStatic(ResourcesPlugin.class);
    resources.when(ResourcesPlugin::getWorkspace).thenReturn(workspace);
    javaCore = mockStatic(JavaCore.class);
    model = mockStatic(JavaModelProject.class);
    model.when(() -> JavaModelProject.parse(any())).thenReturn(ast);
    model.when(() -> JavaModelProject.parse(any(), any())).thenReturn(ast);
    fixes = mockStatic(GlassBoxFixes.class);
    completions = mockStatic(GlassBoxCompletions.class);
    // The usages need bindings; whether a source may hold any is plain text and stays real.
    reflection =
        mockStatic(
            ReflectionUsages.class,
            call ->
                switch (call.getMethod().getName()) {
                  case "testUnits" -> testUnits.getOrDefault(call.getArgument(0), List.of());
                  case "in" -> usages.getOrDefault(call.<String>getArgument(1), List.of());
                  default -> call.callRealMethod();
                });
  }

  @AfterEach
  void closeWorkspace() {
    reflection.close();
    completions.close();
    fixes.close();
    model.close();
    javaCore.close();
    resources.close();
  }

  // ------------------------------------------------------------------ glassbox.fixes

  @Test
  void anAccessErrorInTestCodeGetsTheAccessFixesAsWorkspaceEdits() throws Exception {
    ICompilationUnit test = unit(TEST_URI, TEST_SOURCE, true, true);
    fixes
        .when(() -> GlassBoxFixes.forAccessError(eq(ast), eq(TEST_SOURCE), eq(17), eq(3), any()))
        .thenReturn(List.of(insert("Open x", test, 0, "@A ")));

    Object result = fixes(TEST_URI, 17, 3, GlassBoxCommandHandler.ACCESS);

    assertThat(result)
        .isEqualTo(
            List.of(Map.of("title", "Open x", "changes", List.of(edit(TEST_URI, 0, 0, "@A ")))));
  }

  @Test
  void reflectiveAccessInTestCodeGetsTheRewrite() throws Exception {
    ICompilationUnit test = unit(TEST_URI, TEST_SOURCE, true, true);
    fixes
        .when(() -> GlassBoxFixes.forReflection(eq(ast), eq(TEST_SOURCE), eq(5), any()))
        .thenReturn(List.of(insert("Rewrite", test, 5, "y")));

    assertThat(titles(fixes(TEST_URI, 5, 0, GlassBoxCommandHandler.REFLECTION)))
        .containsExactly("Rewrite");
  }

  @ParameterizedTest
  @ValueSource(booleans = {true, false})
  void aDeclarationLackingAttributesGetsItsFixInMainAndTestCodeAlike(boolean testCode)
      throws Exception {
    String uri = testCode ? TEST_URI : MAIN_URI;
    ICompilationUnit unit = unit(uri, MAIN_SOURCE, testCode, true);
    fixes
        .when(() -> GlassBoxFixes.forMissingAttributes(eq(ast), eq(2), any(Policy.class)))
        .thenReturn(List.of(insert("Add attributes", unit, 0, "@A ")));

    assertThat(titles(fixes(uri, 2, 0, GlassBoxCommandHandler.ATTRIBUTES)))
        .containsExactly("Add attributes");
  }

  @Test
  void theAuditOfMainCodeFillsItsEmptyValuesAsTabStopsOfTheUnitItIsOfferedIn() throws Exception {
    ICompilationUnit main = unit(MAIN_URI, MAIN_SOURCE, false, true);
    ICompilationUnit other = unit(OTHER_URI, MAIN_SOURCE, false, true);
    GlassBoxFixes.Fix audit =
        new GlassBoxFixes.Fix(
            "Add @GlassBoxAudit",
            List.of(change(main, 0, "@Audit(\"\") "), change(other, 0, "@Audit(\"\") ")),
            List.of(8));
    fixes.when(() -> GlassBoxFixes.forAudit(ast, MAIN_SOURCE, 3)).thenReturn(List.of(audit));

    List<Object> result = list(fixes(MAIN_URI, 3, 0, GlassBoxCommandHandler.AUDIT));

    List<Object> changes = list(map(result.get(0)).get("changes"));
    assertThat(map(changes.get(0)))
        .containsEntry("snippet", "@Audit(\"$1\") ")
        .containsEntry("uri", MAIN_URI);
    // The placeholders are offsets in the first unit: the other one gets the plain edit.
    assertThat(map(changes.get(1))).doesNotContainKey("snippet").containsEntry("uri", OTHER_URI);
  }

  @Test
  void aFixWhoseUnitHasNoFileIsLeftOut() throws Exception {
    ICompilationUnit test = unit(TEST_URI, TEST_SOURCE, true, true);
    ICompilationUnit noFile = mock(ICompilationUnit.class);
    ICompilationUnit noLocation = mock(ICompilationUnit.class);
    when(noLocation.getResource()).thenReturn(mock(IFile.class));
    fixes
        .when(() -> GlassBoxFixes.forAccessError(any(), any(), eq(0), eq(0), any()))
        .thenReturn(
            List.of(
                insert("No file", noFile, 0, "x"),
                insert("No location", noLocation, 0, "x"),
                insert("Kept", test, 0, "x")));

    assertThat(titles(fixes(TEST_URI, 0, 0, GlassBoxCommandHandler.ACCESS)))
        .containsExactly("Kept");
  }

  @Test
  void theAuditIsForMainCodeOnlyAndTheAccessFixesForTestCodeOnly() throws Exception {
    unit(TEST_URI, TEST_SOURCE, true, true);
    unit(MAIN_URI, MAIN_SOURCE, false, true);
    fixes
        .when(() -> GlassBoxFixes.forAudit(any(), any(), eq(0)))
        .thenThrow(new AssertionError("no audit in test code"));
    fixes
        .when(() -> GlassBoxFixes.forAccessError(any(), any(), eq(0), eq(0), any()))
        .thenThrow(new AssertionError("no access fix in main code"));

    assertThat(fixes(TEST_URI, 0, 0, GlassBoxCommandHandler.AUDIT)).isEqualTo(List.of());
    assertThat(fixes(MAIN_URI, 0, 0, GlassBoxCommandHandler.ACCESS)).isEqualTo(List.of());
  }

  @ParameterizedTest
  @ValueSource(strings = {GlassBoxCommandHandler.ACCESS, GlassBoxCommandHandler.REFLECTION})
  void aProjectWithoutGlassBoxGetsNoAccessOrReflectionFixes(String kind) throws Exception {
    unit(TEST_URI, TEST_SOURCE, true, false);

    assertThat(fixes(TEST_URI, 0, 0, kind)).isEqualTo(List.of());
    fixes.verifyNoInteractions();
  }

  @Test
  void anUnknownKindAndAnUnknownDocumentGetNoFixes() throws Exception {
    unit(TEST_URI, TEST_SOURCE, true, false);

    assertThat(fixes(TEST_URI, 0, 0, "other")).isEqualTo(List.of());
    assertThat(fixes(uri("/work/elsewhere/X.java"), 0, 0, GlassBoxCommandHandler.ACCESS))
        .isEqualTo(List.of());
    fixes.verifyNoInteractions();
  }

  @Test
  void theUnitOfADocumentIsTheOneThatExistsInAJavaProject() throws Exception {
    // A root project that contains the folders of its subprojects is no Java project; JavaCore
    // still hands out a handle for its file, or none at all.
    ICompilationUnit test = unit(TEST_URI, TEST_SOURCE, true, true);
    IFile inRoot = mock(IFile.class);
    IFile ghost = mock(IFile.class);
    ICompilationUnit missing = mock(ICompilationUnit.class);
    javaCore.when(() -> JavaCore.create(ghost)).thenReturn(missing);
    URI location = URI.create(TEST_URI);
    files.put(location, new IFile[] {inRoot, ghost, files.get(location)[0]});
    fixes
        .when(() -> GlassBoxFixes.forAccessError(any(), any(), eq(0), eq(0), any()))
        .thenReturn(List.of(insert("Found", test, 0, "x")));

    assertThat(titles(fixes(TEST_URI, 0, 0, GlassBoxCommandHandler.ACCESS)))
        .containsExactly("Found");
  }

  // ------------------------------------------------------------------ glassbox.completions

  @Test
  void theMembersAfterADotThatGlassBoxCanOpenBecomeCompletionItems() throws Exception {
    unit(TEST_URI, TEST_SOURCE, true, true);
    IProgressMonitor monitor = mock(IProgressMonitor.class);
    model.when(() -> JavaModelProject.parse(any(), eq(monitor))).thenReturn(ast);
    completions
        .when(() -> GlassBoxCompletions.notOpened(eq(ast), eq(12), any()))
        .thenReturn(List.of(new GlassBoxCompletions.Item("add", true, "int, int", "int", "how")));

    Object result =
        handler.executeCommand(GlassBoxCommandHandler.COMPLETIONS, List.of(TEST_URI, 12), monitor);

    assertThat(result)
        .isEqualTo(
            List.of(
                Map.of(
                    "name", "add",
                    "method", true,
                    "parameters", "int, int",
                    "type", "int",
                    "how", "how")));
  }

  @Test
  void completionsAreForTestCodeOfAProjectThatUsesGlassBox() throws Exception {
    unit(MAIN_URI, MAIN_SOURCE, false, true);
    unit(TEST_URI, TEST_SOURCE, true, false);

    for (String uri : List.of(MAIN_URI, TEST_URI, uri("/work/elsewhere/X.java"))) {
      assertThat(handler.executeCommand(GlassBoxCommandHandler.COMPLETIONS, List.of(uri, 0), null))
          .isEqualTo(List.of());
    }
    completions.verifyNoInteractions();
  }

  // ------------------------------------------------------------------ annotationCompletions

  @Test
  void insideTheArgumentsOfAGlassBoxAnnotationTheConflictsAreSuggested() throws Exception {
    String source = "class A {\n  @com.macstab.glassbox.GlassBox(accept = ) int b;\n}\n";
    unit(MAIN_URI, source, false, true);
    int cursor = source.indexOf("accept = ") + "accept = ".length();

    Map<String, Object> result =
        map(
            handler.executeCommand(
                GlassBoxCommandHandler.ANNOTATION_COMPLETIONS, List.of(MAIN_URI, cursor), null));

    // Nothing typed yet: the suggestions replace from the cursor.
    assertThat(result.get("start"))
        .isEqualTo(Map.of("line", 1, "character", cursor - source.indexOf('\n') - 1));
    assertThat(list(result.get("items")))
        .extracting(item -> map(item).get("text"))
        .contains(
            "com.macstab.glassbox.GlassBox.OVERRIDE", "com.macstab.glassbox.GlassBox.FRAMEWORK");
  }

  @Test
  void annotationCompletionsOutsideGlassBoxAreEmpty() throws Exception {
    unit(MAIN_URI, MAIN_SOURCE, false, true);
    unit(TEST_URI, null, true, true);

    for (String uri : List.of(MAIN_URI, TEST_URI, uri("/work/elsewhere/X.java"))) {
      assertThat(
              handler.executeCommand(
                  GlassBoxCommandHandler.ANNOTATION_COMPLETIONS, List.of(uri, 0), null))
          .isEqualTo(Map.of("items", List.of()));
    }
    // Without the cursor there is nothing to complete.
    assertThat(
            handler.executeCommand(
                GlassBoxCommandHandler.ANNOTATION_COMPLETIONS, List.of(MAIN_URI), null))
        .isEqualTo(List.of());
  }

  // ------------------------------------------------------------------ reflectionUsages

  @Test
  void theReflectiveAccessOfOneTestDocumentIsListedWithItsRange() throws Exception {
    String source = "class CalcTest {\n  Object f = C.class.getDeclaredField(\"x\");\n}\n";
    unit(TEST_URI, source, true, true);
    int at = source.indexOf("C.class");
    usages.put(source, List.of(new ReflectionUsages.Usage(at, 7, "Use @GlassBoxFor")));

    Object result =
        handler.executeCommand(GlassBoxCommandHandler.REFLECTION_USAGES, List.of(TEST_URI), null);

    assertThat(result)
        .isEqualTo(
            List.of(
                Map.of(
                    "uri",
                    TEST_URI,
                    "range",
                    Map.of(
                        "start",
                        Map.of("line", 1, "character", 13),
                        "end",
                        Map.of("line", 1, "character", 20)),
                    "message",
                    "Use @GlassBoxFor")));
  }

  @Test
  void oneDocumentHasReflectionUsagesOnlyAsTestCodeOfAGlassBoxProject() throws Exception {
    String source = "class C { Object f = C.class.getDeclaredField(\"x\"); }";
    unit(MAIN_URI, source, false, true);
    unit(TEST_URI, source, true, false);
    usages.put(source, List.of(new ReflectionUsages.Usage(0, 1, "found")));

    for (String uri : List.of(MAIN_URI, TEST_URI, uri("/work/elsewhere/X.java"))) {
      assertThat(
              handler.executeCommand(GlassBoxCommandHandler.REFLECTION_USAGES, List.of(uri), null))
          .isEqualTo(List.of());
    }
  }

  @Test
  void withoutADocumentEveryTestUnitOfTheGlassBoxProjectsIsSearched() throws Exception {
    String reflective = "class T { Object f = T.class.getDeclaredField(\"x\"); }";
    ICompilationUnit found = unit(TEST_URI, reflective, true, true);
    ICompilationUnit noSource = unit(OTHER_URI, null, true, true);
    ICompilationUnit noFile = mock(ICompilationUnit.class);
    when(noFile.getSource()).thenReturn(reflective);
    ICompilationUnit noLocation = mock(ICompilationUnit.class);
    when(noLocation.getSource()).thenReturn(reflective);
    when(noLocation.getResource()).thenReturn(mock(IFile.class));
    ICompilationUnit plain = unit(MAIN_URI, "class P {}", true, true);
    usages.put(reflective, List.of(new ReflectionUsages.Usage(0, 5, "found")));
    usages.put("class P {}", List.of(new ReflectionUsages.Usage(0, 5, "never searched")));
    IJavaProject glassBox = found.getJavaProject();
    IJavaProject without = mock(IJavaProject.class);
    testUnits.put(glassBox, List.of(noSource, noFile, noLocation, plain, found));
    testUnits.put(without, List.of(unit(uri("/work/b/T.java"), reflective, true, false)));
    IJavaModel javaModel = mock(IJavaModel.class);
    when(javaModel.getJavaProjects()).thenReturn(new IJavaProject[] {without, glassBox});
    javaCore.when(() -> JavaCore.create(root)).thenReturn(javaModel);

    List<Object> result =
        list(handler.executeCommand(GlassBoxCommandHandler.REFLECTION_USAGES, List.of(), null));

    assertThat(result).hasSize(1);
    assertThat(map(result.get(0))).containsEntry("uri", TEST_URI).containsEntry("message", "found");
  }

  @Test
  void aCancelledSearchStopsBeforeTheNextUnit() throws Exception {
    String reflective = "class T { Object f = T.class.getDeclaredField(\"x\"); }";
    unit(TEST_URI, reflective, true, true);
    usages.put(reflective, List.of(new ReflectionUsages.Usage(0, 5, "found")));
    IProgressMonitor running = mock(IProgressMonitor.class);
    IProgressMonitor cancelled = mock(IProgressMonitor.class);
    when(cancelled.isCanceled()).thenReturn(true);

    assertThat(
            list(
                handler.executeCommand(
                    GlassBoxCommandHandler.REFLECTION_USAGES, List.of(TEST_URI), running)))
        .hasSize(1);
    assertThat(
            handler.executeCommand(
                GlassBoxCommandHandler.REFLECTION_USAGES, List.of(TEST_URI), cancelled))
        .isEqualTo(List.of());
  }

  // ------------------------------------------------------------------ testClasspath

  @Test
  void aTestLaunchOfAProjectTheWorkspaceDoesNotKnowKeepsItsPaths() throws Exception {
    org.eclipse.core.resources.IProject project = mock(org.eclipse.core.resources.IProject.class);
    when(root.getProject("demo")).thenReturn(project);
    javaCore.when(() -> JavaCore.create(project)).thenReturn(mock(IJavaProject.class));

    assertThat(
            handler.executeCommand(
                GlassBoxCommandHandler.TEST_CLASSPATH, List.of("demo", List.of("/a.jar")), null))
        .isEqualTo(Map.of("classPaths", List.of("/a.jar")));
    assertThat(
            handler.executeCommand(
                GlassBoxCommandHandler.TEST_CLASSPATH,
                List.of("demo", List.of("/a.jar"), List.of("/m.jar")),
                null))
        .isEqualTo(Map.of("classPaths", List.of("/a.jar"), "modulePaths", List.of("/m.jar")));
  }

  @Test
  void mainCodeThatUsesTheTestApiWithoutTheWordGlassBoxStillGetsItsDeclarationProblems()
      throws Exception {
    String source =
        "package a;\nimport com.macstab.glassbox.api.Conflict;\nclass Calc { Conflict c; }\n";

    assertThat(declarations(source)).hasSize(1);
  }

  @ParameterizedTest
  @NullSource
  @ValueSource(strings = "package a;\nclass Calc {}\n")
  void aUnitWithoutAnythingOfGlassBoxIsNotChecked(String source) throws Exception {
    assertThat(declarations(source)).isEmpty();
  }

  // ------------------------------------------------------------------ helpers

  /** The declarations command on a main unit whose check, if it runs, finds one problem. */
  private List<?> declarations(String source) throws Exception {
    unit(MAIN_URI, source, false, true);
    // The check needs bindings; whether a source may hold a problem is plain text and stays real.
    Problem problem = new Problem(17, 32, Severity.ERROR, "[GB0212] x");
    try (MockedStatic<DeclarationChecks> checks =
        mockStatic(
            DeclarationChecks.class,
            call ->
                call.getMethod().getName().equals("check")
                    ? List.of(problem)
                    : call.callRealMethod())) {
      return list(
          handler.executeCommand(GlassBoxCommandHandler.DECLARATIONS, List.of(MAIN_URI), null));
    }
  }

  private Object fixes(String uri, int offset, int length, String kind) throws Exception {
    return handler.executeCommand(
        GlassBoxCommandHandler.FIXES, List.of(uri, offset, length, kind), null);
  }

  /**
   * A unit of the workspace at {@code uri}, test code or not, in a project that uses GlassBox or
   * not.
   */
  private ICompilationUnit unit(String uri, String source, boolean test, boolean glassBox)
      throws Exception {
    ICompilationUnit unit = mock(ICompilationUnit.class);
    IFile file = mock(IFile.class);
    when(file.getLocationURI()).thenReturn(URI.create(uri));
    when(unit.getResource()).thenReturn(file);
    when(unit.exists()).thenReturn(true);
    when(unit.getSource()).thenReturn(source);
    IJavaProject project = mock(IJavaProject.class);
    when(project.findType("com.macstab.glassbox.GlassBox"))
        .thenReturn(glassBox ? mock(IType.class) : null);
    when(unit.getJavaProject()).thenReturn(project);
    model.when(() -> JavaModelProject.isTest(unit)).thenReturn(test);
    javaCore.when(() -> JavaCore.create(file)).thenReturn(unit);
    files.put(URI.create(uri), new IFile[] {file});
    return unit;
  }

  private static GlassBoxFixes.Change change(ICompilationUnit unit, int offset, String text) {
    // Answered, not stubbed: the fixes are built inside the stubbing of the call that returns them.
    CompilationUnit changed =
        mock(
            CompilationUnit.class,
            call -> "getJavaElement".equals(call.getMethod().getName()) ? unit : null);
    return new GlassBoxFixes.Change(changed, new InsertEdit(offset, text));
  }

  private static GlassBoxFixes.Fix insert(
      String label, ICompilationUnit unit, int offset, String text) {
    return new GlassBoxFixes.Fix(label, List.of(change(unit, offset, text)), List.of());
  }

  private static Map<String, Object> edit(String uri, int line, int character, String text) {
    Map<String, Object> position = Map.of("line", line, "character", character);
    return Map.of("uri", uri, "range", Map.of("start", position, "end", position), "newText", text);
  }

  @SuppressWarnings("unchecked")
  private static Map<String, Object> map(Object value) {
    return (Map<String, Object>) value;
  }

  @SuppressWarnings("unchecked")
  private static List<Object> list(Object value) {
    return (List<Object>) value;
  }

  private static List<Object> titles(Object fixes) {
    List<Object> titles = new ArrayList<>();
    for (Object fix : list(fixes)) {
      titles.add(map(fix).get("title"));
    }
    return titles;
  }
}
