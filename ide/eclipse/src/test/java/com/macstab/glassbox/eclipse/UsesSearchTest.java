/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.eclipse;

import static com.macstab.glassbox.eclipse.Fakes.fake;
import static com.macstab.glassbox.eclipse.Fakes.unexpected;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.CALLS_REAL_METHODS;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockConstruction;
import static org.mockito.Mockito.verify;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;

import org.eclipse.core.resources.IFile;
import org.eclipse.core.runtime.CoreException;
import org.eclipse.core.runtime.IStatus;
import org.eclipse.core.runtime.NullProgressMonitor;
import org.eclipse.core.runtime.OperationCanceledException;
import org.eclipse.core.runtime.Path;
import org.eclipse.core.runtime.Status;
import org.eclipse.jdt.core.Flags;
import org.eclipse.jdt.core.ICompilationUnit;
import org.eclipse.jdt.core.IJavaElement;
import org.eclipse.jdt.core.IMethod;
import org.eclipse.jdt.core.IType;
import org.eclipse.jdt.core.JavaModelException;
import org.eclipse.jdt.core.search.SearchMatch;
import org.eclipse.jface.text.Region;
import org.eclipse.jface.viewers.OpenEvent;
import org.eclipse.jface.viewers.StructuredViewer;
import org.eclipse.jface.viewers.TableViewer;
import org.eclipse.jface.viewers.TreePath;
import org.eclipse.jface.viewers.TreeSelection;
import org.eclipse.jface.viewers.TreeViewer;
import org.eclipse.search.ui.NewSearchUI;
import org.eclipse.search.ui.text.AbstractTextSearchResult;
import org.eclipse.search.ui.text.AbstractTextSearchViewPage;
import org.eclipse.search.ui.text.Match;
import org.eclipse.search2.internal.ui.basic.views.TreeViewerNavigator;
import org.eclipse.ui.IEditorInput;
import org.eclipse.ui.IEditorPart;
import org.eclipse.ui.IFileEditorInput;
import org.eclipse.ui.IWorkbenchPage;
import org.eclipse.ui.part.IPageSite;
import org.junit.jupiter.api.Test;
import org.mockito.MockedConstruction;

/** The query a click on "N uses in tests" runs, its result and the page that shows it. */
class UsesSearchTest {

  private static final String SOURCE = "class A {\n  int a = x.state;\n  int b = x.state;\n}\n";

  private static IFile file(String name) {
    return fake(
        IFile.class,
        (method, args) ->
            switch (method) {
              case "getName" -> name;
              case "getFullPath" -> new Path("/demo/src/test/" + name);
              case "getParent" ->
                  fake(
                      org.eclipse.core.resources.IContainer.class,
                      (m, a) ->
                          m.equals("getFullPath") ? new Path("/demo/src/test") : unexpected(m));
              default -> unexpected(method);
            });
  }

  private static IJavaElement inUnit(String source) {
    ICompilationUnit unit =
        fake(
            ICompilationUnit.class,
            (method, args) -> method.equals("getSource") ? source : unexpected(method));
    return fake(
        IJavaElement.class,
        (method, args) -> method.equals("getAncestor") ? unit : unexpected(method));
  }

  private static SearchMatch use(IFile file, IJavaElement user, int offset) {
    return new SearchMatch(user, SearchMatch.A_ACCURATE, offset, 5, null, file);
  }

  private static IJavaElement named(String name, IJavaElement parent) {
    return fake(
        IJavaElement.class,
        (method, args) ->
            switch (method) {
              case "getElementName" -> name;
              case "getParent" -> parent;
              default -> unexpected(method);
            });
  }

  private static IType type(String name) {
    return fake(
        IType.class, (method, args) -> method.equals("getElementName") ? name : unexpected(method));
  }

  private static UsesSearchQuery query(List<SearchMatch> uses) {
    return new UsesSearchQuery(named("state", type("Calc")), (element, monitor) -> uses);
  }

  @Test
  void theResultHoldsExactlyTheUsesTheFinderReturnsWithTheirLines() {
    IFile first = file("CalcTest.java");
    IFile second = file("OtherTest.java");
    IJavaElement user = inUnit(SOURCE);
    UsesSearchQuery query =
        query(
            List.of(
                use(first, user, SOURCE.indexOf("state")),
                use(first, user, SOURCE.lastIndexOf("state")),
                use(second, user, SOURCE.lastIndexOf("}"))));

    IStatus status = query.run(new NullProgressMonitor());

    assertThat(status.isOK()).isTrue();
    AbstractTextSearchResult result = (AbstractTextSearchResult) query.getSearchResult();
    assertThat(result.getElementsCount()).isEqualTo(2);
    assertThat(result.getMatchCount()).isEqualTo(3);
    UsesMatch[] inFirst = java.util.Arrays.copyOf(result.getMatches(first), 2, UsesMatch[].class);
    assertThat(inFirst)
        .extracting(UsesMatch::line, UsesMatch::text, Match::getOffset, Match::getLength)
        .containsExactlyInAnyOrder(
            org.assertj.core.groups.Tuple.tuple(2, "int a = x.state;", SOURCE.indexOf("state"), 5),
            org.assertj.core.groups.Tuple.tuple(
                3, "int b = x.state;", SOURCE.lastIndexOf("state"), 5));
    assertThat(((UsesMatch) result.getMatches(second)[0]).text()).isEqualTo("}");
  }

  @Test
  void aUseOnTheLastLineWithoutANewlineKeepsTheWholeLine() {
    String source = "int a;\nint b = x.state";
    IFile file = file("T.java");
    UsesSearchQuery query = query(List.of(use(file, inUnit(source), source.indexOf("state"))));

    query.run(new NullProgressMonitor());

    UsesMatch match =
        (UsesMatch) ((AbstractTextSearchResult) query.getSearchResult()).getMatches(file)[0];
    assertThat(match.text()).isEqualTo("int b = x.state");
    assertThat(match.line()).isEqualTo(2);
  }

  private static UsesMatch only(UsesSearchQuery query, IFile file) {
    return (UsesMatch) ((AbstractTextSearchResult) query.getSearchResult()).getMatches(file)[0];
  }

  @Test
  void linesEndAtEveryLineDelimiter() {
    String source = "int a;\rint b = x.state;\r\nint c;\nint d = x.state;\r";
    IFile file = file("T.java");
    UsesSearchQuery query =
        query(
            List.of(
                use(file, inUnit(source), source.indexOf("state")),
                use(file, inUnit(source), source.lastIndexOf("state"))));

    query.run(new NullProgressMonitor());

    assertThat(
            java.util.Arrays.stream(
                    ((AbstractTextSearchResult) query.getSearchResult()).getMatches(file))
                .map(UsesMatch.class::cast))
        .extracting(UsesMatch::line, UsesMatch::text)
        .containsExactlyInAnyOrder(
            org.assertj.core.groups.Tuple.tuple(2, "int b = x.state;"),
            org.assertj.core.groups.Tuple.tuple(4, "int d = x.state;"));
  }

  @Test
  void aUseWithoutAnOffsetIsOnTheFirstLine() {
    IFile file = file("T.java");
    UsesSearchQuery query = query(List.of(use(file, inUnit(SOURCE), -1)));

    query.run(new NullProgressMonitor());

    assertThat(only(query, file).line()).isEqualTo(1);
    assertThat(only(query, file).text()).isEqualTo("class A {");
  }

  @Test
  void theSourceOfACompilationUnitIsReadOnceForAllItsUses() {
    List<String> calls = new ArrayList<>();
    ICompilationUnit unit =
        fake(
            ICompilationUnit.class,
            calls,
            (method, args) -> method.equals("getSource") ? SOURCE : unexpected(method));
    IJavaElement user =
        fake(
            IJavaElement.class,
            (method, args) -> method.equals("getAncestor") ? unit : unexpected(method));
    IFile file = file("T.java");

    query(List.of(use(file, user, 12), use(file, user, 30))).run(new NullProgressMonitor());

    assertThat(calls).containsExactly("getSource");
  }

  @Test
  void aUseWhoseSourceIsUnknownStillHasItsOffset() {
    IFile file = file("T.java");
    UsesSearchQuery query = query(List.of(use(file, inUnit(null), 7)));

    query.run(new NullProgressMonitor());

    UsesMatch match =
        (UsesMatch) ((AbstractTextSearchResult) query.getSearchResult()).getMatches(file)[0];
    assertThat(match.getOffset()).isEqualTo(7);
    assertThat(match.text()).isEmpty();
    assertThat(match.line()).isEqualTo(1);
  }

  @Test
  void aMemberWithoutUsesGivesAnEmptyResultAndRunningAgainReplacesTheEarlierOne() {
    List<SearchMatch> uses = new ArrayList<>();
    IFile file = file("T.java");
    uses.add(use(file, inUnit(SOURCE), 12));
    UsesSearchQuery query = query(uses);
    query.run(new NullProgressMonitor());
    AbstractTextSearchResult result = (AbstractTextSearchResult) query.getSearchResult();
    assertThat(result.getMatchCount()).isEqualTo(1);
    assertThat(query.getLabel()).isEqualTo("'Calc.state' - 1 use in tests");

    uses.clear();
    query.run(new NullProgressMonitor());

    assertThat(query.getSearchResult()).isSameAs(result);
    assertThat(result.hasMatches()).isFalse();
    assertThat(query.getLabel()).isEqualTo("'Calc.state' - 0 uses in tests");
  }

  /** Throws a checked exception from an answer of a fake, as the interface declares it. */
  @SuppressWarnings("unchecked")
  private static <E extends Throwable> Object sneakyThrow(Throwable error) throws E {
    throw (E) error;
  }

  private static IMethod method(
      String name, IJavaElement parent, int flags, boolean constructor, String... parameters) {
    return fake(
        IMethod.class,
        (call, args) ->
            switch (call) {
              case "getElementName" -> name;
              case "getParent" -> parent;
              case "getParameterTypes" -> parameters;
              case "getFlags" -> flags;
              case "isConstructor" -> constructor;
              default -> unexpected(call);
            });
  }

  @Test
  void theLabelNamesAMethodWithItsParameterTypes() {
    IMethod method =
        method("reset", type("Client"), 0, false, "QString;", "I", "[Qjava.util.List<QString;>;");
    IMethod noParameters = method("close", named("p", null), 0, false);

    assertThat(UsesSearchQuery.nameOf(method))
        .isEqualTo("Client.reset(String, int, List<String>[])");
    assertThat(UsesSearchQuery.nameOf(noParameters)).isEqualTo("close()");
  }

  @Test
  void theLabelNamesAConstructorAsJdtDoesAndAVarargsParameterWithDots() {
    IMethod constructor = method("Calc", type("Calc"), 0, true, "I");
    IMethod varargs =
        method("log", type("Client"), Flags.AccVarargs, false, "QString;", "[QObject;");
    IMethod array = method("log", type("Client"), 0, false, "[QObject;");

    assertThat(UsesSearchQuery.nameOf(constructor)).isEqualTo("Calc(int)");
    assertThat(UsesSearchQuery.nameOf(varargs)).isEqualTo("Client.log(String, Object...)");
    assertThat(UsesSearchQuery.nameOf(array)).isEqualTo("Client.log(Object[])");
  }

  @Test
  void aMethodWhoseFlagsOrKindCannotBeReadIsLabelledAsAPlainMethod() {
    IMethod unreadable =
        fake(
            IMethod.class,
            (call, args) ->
                switch (call) {
                  case "getElementName" -> "log";
                  case "getParent" -> type("Client");
                  case "getParameterTypes" -> new String[] {"[QObject;"};
                  case "getFlags", "isConstructor" ->
                      sneakyThrow(new JavaModelException(new CoreException(Status.error("x"))));
                  default -> unexpected(call);
                });

    assertThat(UsesSearchQuery.nameOf(unreadable)).isEqualTo("Client.log(Object[])");
  }

  @Test
  void theResultIsWatchedForDeletedFilesOnceHoweverOftenTheQueryRuns() {
    List<UsesSearchResult> watched = new ArrayList<>();
    UsesSearchQuery query =
        new UsesSearchQuery(
            named("state", type("Calc")), (element, monitor) -> List.of(), watched::add);
    assertThat(watched).isEmpty();

    query.run(new NullProgressMonitor());
    query.run(new NullProgressMonitor());

    assertThat(watched).containsExactly((UsesSearchResult) query.getSearchResult());
  }

  @Test
  void theQueryCanBeRunAgainAndInTheBackground() {
    UsesSearchQuery query = query(List.of());

    assertThat(query.canRerun()).isTrue();
    assertThat(query.canRunInBackground()).isTrue();
  }

  @Test
  void aSearchThatFailsOrIsCancelledEndsWithThatStatus() {
    IStatus failure = new Status(IStatus.ERROR, "x", "search broke");
    UsesSearchQuery broken =
        new UsesSearchQuery(
            named("state", null),
            (element, monitor) -> {
              throw new CoreException(failure);
            });
    UsesSearchQuery cancelled =
        new UsesSearchQuery(
            named("state", null),
            (element, monitor) -> {
              throw new OperationCanceledException();
            });

    assertThat(broken.run(new NullProgressMonitor())).isSameAs(failure);
    assertThat(cancelled.run(new NullProgressMonitor()).matches(IStatus.CANCEL)).isTrue();
  }

  @Test
  void theLabelOfACancelledSearchSaysSoUntilItRunsToTheEnd() {
    IFile file = file("T.java");
    List<SearchMatch> uses = List.of(use(file, inUnit(SOURCE), 12));
    boolean[] cancel = {true};
    UsesSearchQuery query =
        new UsesSearchQuery(
            named("state", type("Calc")),
            (element, monitor) -> {
              if (cancel[0]) {
                throw new OperationCanceledException();
              }
              return uses;
            });

    query.run(new NullProgressMonitor());
    assertThat(query.getLabel()).isEqualTo("'Calc.state' - 0 uses in tests (canceled)");

    cancel[0] = false;
    query.run(new NullProgressMonitor());
    assertThat(query.getLabel()).isEqualTo("'Calc.state' - 1 use in tests");
  }

  @Test
  void theResultIsDescribedByItsQueryAndAnswersForItsFilesAndEditors() {
    IFile file = file("T.java");
    UsesSearchQuery query = query(List.of(use(file, inUnit(SOURCE), 12)));
    query.run(new NullProgressMonitor());
    UsesSearchResult result = (UsesSearchResult) query.getSearchResult();
    IFileEditorInput input =
        fake(IFileEditorInput.class, (m, a) -> m.equals("getFile") ? file : unexpected(m));
    IEditorPart shown =
        fake(IEditorPart.class, (m, a) -> m.equals("getEditorInput") ? input : unexpected(m));
    IEditorPart other =
        fake(
            IEditorPart.class,
            (m, a) ->
                m.equals("getEditorInput")
                    ? fake(IEditorInput.class, (n, b) -> unexpected(n))
                    : unexpected(m));
    Match match = result.getMatches(file)[0];

    assertThat(result.getLabel()).isEqualTo("'Calc.state' - 1 use in tests");
    assertThat(result.getTooltip()).isEqualTo(result.getLabel());
    assertThat(result.getQuery()).isSameAs(query);
    assertThat(result.getFileMatchAdapter()).isSameAs(result);
    assertThat(result.getEditorMatchAdapter()).isSameAs(result);
    assertThat(result.getFile(file)).isSameAs(file);
    assertThat(result.getFile("not a file")).isNull();
    assertThat(result.computeContainedMatches(result, file)).containsExactly(match);
    assertThat(result.isShownInEditor(match, shown)).isTrue();
    assertThat(result.isShownInEditor(match, other)).isFalse();
    IFileEditorInput elsewhere =
        fake(
            IFileEditorInput.class,
            (m, a) -> m.equals("getFile") ? file("Else.java") : unexpected(m));
    assertThat(
            result.isShownInEditor(
                match,
                fake(
                    IEditorPart.class,
                    (m, a) -> m.equals("getEditorInput") ? elsewhere : unexpected(m))))
        .isFalse();
    assertThat(result.computeContainedMatches(result, shown)).containsExactly(match);
    assertThat(result.computeContainedMatches(result, other)).isEmpty();
  }

  @Test
  void aFileIsLabelledWithItsFolderAndUsesAndAUseWithItsLine() {
    IFile file = file("CalcTest.java");
    UsesSearchQuery query =
        query(List.of(use(file, inUnit(SOURCE), 12), use(file, inUnit(SOURCE), 30)));
    query.run(new NullProgressMonitor());
    AbstractTextSearchResult result = (AbstractTextSearchResult) query.getSearchResult();
    var labels = new UsesSearchPage.Labels(() -> result);
    IFile single = file("OneTest.java");
    UsesSearchQuery oneUse = query(List.of(use(single, inUnit(SOURCE), 12)));
    oneUse.run(new NullProgressMonitor());
    var oneLabels =
        new UsesSearchPage.Labels(() -> (AbstractTextSearchResult) oneUse.getSearchResult());

    assertThat(labels.getText(file)).isEqualTo("CalcTest.java - /demo/src/test (2 uses)");
    assertThat(oneLabels.getText(single)).isEqualTo("OneTest.java - /demo/src/test (1 use)");
    assertThat(labels.getText(result.getMatches(file)[0])).isEqualTo("2: int a = x.state;");
  }

  @Test
  void theTreeHasTheTestFilesAtTheTopAndTheirUsesBelow() {
    IFile file = file("CalcTest.java");
    UsesSearchQuery query = query(List.of(use(file, inUnit(SOURCE), 12)));
    query.run(new NullProgressMonitor());
    AbstractTextSearchResult result = (AbstractTextSearchResult) query.getSearchResult();
    var content = new UsesSearchPage.Files(() -> result);
    Match match = result.getMatches(file)[0];

    assertThat(content.getElements(result)).containsExactly(file);
    assertThat(content.getChildren(file)).containsExactly(match);
    assertThat(content.getParent(match)).isSameAs(file);
    assertThat(content.getParent(file)).isNull();
    assertThat(content.hasChildren(file)).isTrue();
    assertThat(content.hasChildren(match)).isFalse();
    content.inputChanged(null, null, result);
  }

  @Test
  void theTestFilesAreListedByPathWhateverTheOrderTheyWereFoundIn() {
    List<String> names =
        List.of("HTest", "CTest", "ETest", "BTest", "GTest", "ATest", "FTest", "DTest");
    List<SearchMatch> uses = new ArrayList<>();
    for (String name : names) {
      uses.add(use(file(name + ".java"), inUnit(SOURCE), 12));
    }
    UsesSearchQuery query = query(uses);
    query.run(new NullProgressMonitor());
    AbstractTextSearchResult result = (AbstractTextSearchResult) query.getSearchResult();

    assertThat(new UsesSearchPage.Files(() -> result).getElements(result))
        .extracting(file -> ((IFile) file).getName())
        .containsExactly(
            "ATest.java",
            "BTest.java",
            "CTest.java",
            "DTest.java",
            "ETest.java",
            "FTest.java",
            "GTest.java",
            "HTest.java");
  }

  @Test
  void thePageSetsUpItsTreeAndRefreshesItOnChanges() throws Exception {
    StructuredViewer viewer = mock(StructuredViewer.class);
    // The constructor of the page needs the running Search plugin: the integration test has it.
    UsesSearchPage page = mock(UsesSearchPage.class, CALLS_REAL_METHODS);
    set(page, "fViewer", viewer);
    TreeViewer tree = mock(TreeViewer.class);

    page.elementsChanged(new Object[0]);
    page.clear();
    page.configureTreeViewer(tree);

    verify(viewer, org.mockito.Mockito.times(2)).refresh();
    verify(tree).setContentProvider(org.mockito.ArgumentMatchers.isA(UsesSearchPage.Files.class));
    verify(tree).setLabelProvider(org.mockito.ArgumentMatchers.isA(UsesSearchPage.Labels.class));
    assertThatThrownBy(() -> page.configureTableViewer(mock(TableViewer.class)))
        .isInstanceOf(UnsupportedOperationException.class);
  }

  /** Sets a field of the Search view's page, which only its constructor and display fill. */
  private static void set(UsesSearchPage page, String field, Object value) throws Exception {
    Field f = AbstractTextSearchViewPage.class.getDeclaredField(field);
    f.setAccessible(true);
    f.set(page, value);
  }

  /** A result of one file with one use, and the page showing it with that use selected. */
  private static final class ShownUse implements AutoCloseable {

    final IFile file = file("CalcTest.java");
    final UsesMatch use = new UsesMatch(file, 12, 5, 2, "int a = x.state;");
    final UsesSearchResult result = (UsesSearchResult) query(List.of()).getSearchResult();
    final List<Object[]> opened = new ArrayList<>();
    final TreeViewer viewer = mock(TreeViewer.class);
    final UsesSearchPage page;
    final IWorkbenchPage workbench = mock(IWorkbenchPage.class);
    // The page moves on to the next item with a navigator that needs a display and SWT.
    final MockedConstruction<TreeViewerNavigator> navigator =
        mockConstruction(TreeViewerNavigator.class);

    ShownUse(boolean selectTheFile) throws Exception {
      result.addMatch(use);
      IPageSite site = mock(IPageSite.class);
      doReturn(workbench).when(site).getPage();
      doReturn(
              new TreeSelection(
                  new TreePath(selectTheFile ? new Object[] {file} : new Object[] {file, use})))
          .when(viewer)
          .getStructuredSelection();
      doReturn(new UsesSearchPage.Files(() -> result)).when(viewer).getContentProvider();
      // The real constructor needs the running Search plugin and a display: the page is given
      // the state the Search view would have set, and is asked what it would open.
      page =
          mock(
              UsesSearchPage.class,
              call ->
                  switch (call.getMethod().getName()) {
                    case "getSite" -> site;
                    case "getCurrentMatchLocation" -> {
                      Match match = call.getArgument(0);
                      yield new Region(match.getOffset(), match.getLength());
                    }
                    case "openAndSelect" -> {
                      opened.add(call.getArguments());
                      yield null;
                    }
                    default -> call.callRealMethod();
                  });
      set(page, "fViewer", viewer);
      set(page, "fInput", result);
      set(page, "fCurrentMatchIndex", -1);
    }

    @Override
    public void close() {
      navigator.close();
    }

    void doubleClick() throws Exception {
      Method handleOpen =
          AbstractTextSearchViewPage.class.getDeclaredMethod("handleOpen", OpenEvent.class);
      handleOpen.setAccessible(true);
      handleOpen.invoke(page, new OpenEvent(viewer, viewer.getStructuredSelection()));
    }

    void assertOpenedTheUse() {
      assertThat(opened).hasSize(1);
      assertThat(opened.get(0)).startsWith(workbench, file, 12, 5);
    }
  }

  @Test
  void aDoubleClickOnAUseOpensItsTestFileAtTheUse() throws Exception {
    try (ShownUse shown = new ShownUse(false)) {
      shown.doubleClick();

      shown.assertOpenedTheUse();
    }
  }

  @Test
  void nextMatchLandsOnTheSelectedUse() throws Exception {
    try (ShownUse shown = new ShownUse(false)) {
      shown.page.gotoNextMatch();

      shown.assertOpenedTheUse();
    }
  }

  @Test
  void previousMatchLandsOnTheSelectedUse() throws Exception {
    try (ShownUse shown = new ShownUse(false)) {
      shown.page.gotoPreviousMatch();

      shown.assertOpenedTheUse();
    }
  }

  @Test
  void removingTheSelectedUseRemovesThatUseFromTheResult() throws Exception {
    try (ShownUse shown = new ShownUse(false)) {
      shown.page.internalRemoveSelected();

      assertThat(shown.result.hasMatches()).isFalse();
    }
  }

  @Test
  void aTestFileRowShowsNoMatchOfItsOwnButCountsItsUsesForTheView() throws Exception {
    try (ShownUse shown = new ShownUse(true)) {
      assertThat(shown.page.getDisplayedMatchCount(shown.file)).isZero();
      assertThat(shown.page.getDisplayedMatches(shown.file)).isEmpty();
      assertThat(shown.page.getDisplayedMatchCount(shown.use)).isEqualTo(1);
      assertThat(shown.page.getDisplayedMatches(shown.use)).containsExactly(shown.use);
      shown.doubleClick();
      assertThat(shown.opened).isEmpty();
      verify(shown.viewer).setExpandedState(shown.file, true);
    }
  }

  @Test
  void aMatchIsOpenedInTheEditorOfTheSearchViewsPage() throws Exception {
    IFile file = file("CalcTest.java");
    List<Object[]> opened = new ArrayList<>();
    IWorkbenchPage workbench = mock(IWorkbenchPage.class);
    IPageSite site = mock(IPageSite.class);
    doReturn(workbench).when(site).getPage();
    // The platform's editor opener needs a workbench window: the page is asked what it would open.
    UsesSearchPage page =
        mock(
            UsesSearchPage.class,
            call ->
                switch (call.getMethod().getName()) {
                  case "getSite" -> site;
                  case "openAndSelect" -> {
                    opened.add(call.getArguments());
                    yield null;
                  }
                  default -> call.callRealMethod();
                });

    page.showMatch(new Match(file, 12, 5), 12, 5, true);

    assertThat(opened).hasSize(1);
    assertThat(opened.get(0)).containsExactly(workbench, file, 12, 5, true);
  }

  @Test
  void aClickOnTheUsesLineStartsTheQueryOfItsMemberInTheBackground() throws Exception {
    // The Search view's own start needs a workbench: the click is checked up to that call.
    OpenedCodeMinings.Mining mining =
        new OpenedCodeMinings.Mining(
            0,
            new org.eclipse.jface.text.Document("class A {}"),
            new OpenedCodeMinings(),
            "Opened for tests by @GlassBox · 0 uses in tests",
            named("state", type("Calc")));
    try (var search = org.mockito.Mockito.mockStatic(NewSearchUI.class)) {
      mining.getAction().accept(null);

      var started = org.mockito.ArgumentCaptor.forClass(org.eclipse.search.ui.ISearchQuery.class);
      search.verify(() -> NewSearchUI.runQueryInBackground(started.capture()));
      assertThat(started.getValue()).isInstanceOf(UsesSearchQuery.class);
      assertThat(started.getValue().getLabel()).isEqualTo("'Calc.state' - 0 uses in tests");
    }
  }
}
