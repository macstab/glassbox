/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.eclipse;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.List;

import org.eclipse.core.resources.IFile;
import org.eclipse.core.resources.IFolder;
import org.eclipse.core.resources.IResource;
import org.eclipse.core.resources.IResourceChangeEvent;
import org.eclipse.core.resources.IResourceDelta;
import org.eclipse.core.resources.IResourceDeltaVisitor;
import org.eclipse.core.resources.IWorkspace;
import org.eclipse.core.resources.ResourcesPlugin;
import org.eclipse.core.runtime.CoreException;
import org.eclipse.core.runtime.ILog;
import org.eclipse.core.runtime.Platform;
import org.eclipse.core.runtime.Status;
import org.eclipse.search.ui.ISearchQuery;
import org.eclipse.search.ui.NewSearchUI;
import org.junit.jupiter.api.Test;

/** The updater that takes the uses of a deleted test file out of the result. */
class UsesSearchUpdaterTest {

  private final UsesSearchResult result =
      (UsesSearchResult)
          new UsesSearchQuery(null, (element, monitor) -> List.of()).getSearchResult();

  private static IFile file(String name) {
    IFile file = mock(IFile.class);
    when(file.getName()).thenReturn(name);
    return file;
  }

  private static IResourceDelta delta(int kind, IResource resource, IResourceDelta... children)
      throws CoreException {
    IResourceDelta delta = mock(IResourceDelta.class);
    when(delta.getKind()).thenReturn(kind);
    when(delta.getResource()).thenReturn(resource);
    doAnswer(
            call -> {
              IResourceDeltaVisitor visitor = call.getArgument(0);
              if (visitor.visit(delta)) {
                for (IResourceDelta child : children) {
                  child.accept(visitor);
                }
              }
              return null;
            })
        .when(delta)
        .accept(any(IResourceDeltaVisitor.class));
    return delta;
  }

  private static IResourceChangeEvent event(IResourceDelta delta) {
    IResourceChangeEvent event = mock(IResourceChangeEvent.class);
    when(event.getDelta()).thenReturn(delta);
    return event;
  }

  private UsesMatch use(IFile file) {
    UsesMatch use = new UsesMatch(file, 1, 5, 1, "x.state");
    result.addMatch(use);
    return use;
  }

  @Test
  void aDeletedTestFileLosesItsUsesAndTheOthersKeepTheirs() throws Exception {
    IFile deleted = file("Gone.java");
    IFile kept = file("Kept.java");
    IFile changed = file("Changed.java");
    IFile added = file("Added.java");
    IFolder folder = mock(IFolder.class);
    IFile inFolder = file("InFolder.java");
    use(deleted);
    UsesMatch keptUse = use(kept);
    UsesMatch changedUse = use(changed);
    use(inFolder);
    IResourceDelta root =
        delta(
            IResourceDelta.CHANGED,
            mock(IResource.class),
            delta(IResourceDelta.REMOVED, deleted),
            delta(IResourceDelta.CHANGED, changed),
            delta(IResourceDelta.ADDED, added, delta(IResourceDelta.REMOVED, kept)),
            delta(IResourceDelta.REMOVED, folder, delta(IResourceDelta.REMOVED, inFolder)));

    new UsesSearchUpdater(result).resourceChanged(event(root));

    assertThat(result.getElements()).containsExactlyInAnyOrder(kept, changed);
    assertThat(result.getMatches(kept)).containsExactly(keptUse);
    assertThat(result.getMatches(changed)).containsExactly(changedUse);
  }

  @Test
  void anEventWithoutADeltaChangesNothing() {
    IFile file = file("T.java");
    use(file);

    new UsesSearchUpdater(result).resourceChanged(event(null));

    assertThat(result.getMatchCount()).isEqualTo(1);
  }

  @Test
  void aDeltaThatCannotBeVisitedIsLoggedAndTheResultStays() throws Exception {
    IFile file = file("T.java");
    use(file);
    IResourceDelta broken = mock(IResourceDelta.class);
    CoreException failure = new CoreException(Status.error("no delta"));
    doThrow(failure).when(broken).accept(any(IResourceDeltaVisitor.class));
    ILog log = mock(ILog.class);

    try (var platform = mockStatic(Platform.class)) {
      platform.when(() -> Platform.getLog(UsesSearchUpdater.class)).thenReturn(log);
      new UsesSearchUpdater(result).resourceChanged(event(broken));
    }

    verify(log).error("GlassBox: cannot update the uses of the deleted test files", failure);
    assertThat(result.getMatchCount()).isEqualTo(1);
  }

  @Test
  void theUpdaterListensToTheWorkspaceAndTheQueriesAndLetsGoWhenItsQueryIsRemoved() {
    IWorkspace workspace = mock(IWorkspace.class);
    ISearchQuery own = result.getQuery();
    ISearchQuery other = mock(ISearchQuery.class);
    doReturn(mock(UsesSearchResult.class)).when(other).getSearchResult();
    var updater = org.mockito.ArgumentCaptor.forClass(UsesSearchUpdater.class);

    try (var search = mockStatic(NewSearchUI.class);
        var resources = mockStatic(ResourcesPlugin.class)) {
      resources.when(ResourcesPlugin::getWorkspace).thenReturn(workspace);
      UsesSearchUpdater.watch(result);
      search.verify(() -> NewSearchUI.addQueryListener(updater.capture()));
      verify(workspace).addResourceChangeListener(updater.getValue());

      updater.getValue().queryAdded(own);
      updater.getValue().queryStarting(own);
      updater.getValue().queryFinished(own);
      updater.getValue().queryRemoved(other);
      verify(workspace, org.mockito.Mockito.never()).removeResourceChangeListener(any());
      search.verify(() -> NewSearchUI.removeQueryListener(any()), org.mockito.Mockito.never());

      updater.getValue().queryRemoved(own);
      verify(workspace).removeResourceChangeListener(updater.getValue());
      search.verify(() -> NewSearchUI.removeQueryListener(updater.getValue()));
    }
  }
}
