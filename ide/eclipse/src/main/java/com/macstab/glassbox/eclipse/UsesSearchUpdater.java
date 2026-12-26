/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.eclipse;

import org.eclipse.core.resources.IFile;
import org.eclipse.core.resources.IResourceChangeEvent;
import org.eclipse.core.resources.IResourceChangeListener;
import org.eclipse.core.resources.IResourceDelta;
import org.eclipse.core.resources.ResourcesPlugin;
import org.eclipse.core.runtime.CoreException;
import org.eclipse.core.runtime.Platform;
import org.eclipse.search.ui.IQueryListener;
import org.eclipse.search.ui.ISearchQuery;
import org.eclipse.search.ui.NewSearchUI;

/**
 * Takes the uses of a deleted test file out of a {@link UsesSearchResult}, as the Search view does
 * for its own file results, so that opening a use never leads to a file that is gone. It listens
 * from the first run of the query until the Search view drops the query from its history.
 */
final class UsesSearchUpdater implements IResourceChangeListener, IQueryListener {

  private final UsesSearchResult result;

  UsesSearchUpdater(UsesSearchResult result) {
    this.result = result;
  }

  /**
   * Starts updating a result with the changes of the workspace.
   *
   * @param result the result of a query that is about to run
   */
  static void watch(UsesSearchResult result) {
    UsesSearchUpdater updater = new UsesSearchUpdater(result);
    NewSearchUI.addQueryListener(updater);
    ResourcesPlugin.getWorkspace().addResourceChangeListener(updater);
  }

  @Override
  public void resourceChanged(IResourceChangeEvent event) {
    IResourceDelta delta = event.getDelta();
    if (delta == null) {
      return;
    }
    try {
      delta.accept(change -> {
        if (change.getKind() == IResourceDelta.REMOVED
            && change.getResource() instanceof IFile file) {
          result.removeMatches(result.getMatches(file));
        }
        return change.getKind() != IResourceDelta.ADDED;
      });
    } catch (CoreException e) {
      Platform.getLog(UsesSearchUpdater.class)
          .error("GlassBox: cannot update the uses of the deleted test files", e);
    }
  }

  @Override
  public void queryRemoved(ISearchQuery query) {
    if (result.equals(query.getSearchResult())) {
      ResourcesPlugin.getWorkspace().removeResourceChangeListener(this);
      NewSearchUI.removeQueryListener(this);
    }
  }

  @Override
  public void queryAdded(ISearchQuery query) {
    // Only the removal of the own query matters.
  }

  @Override
  public void queryStarting(ISearchQuery query) {
    // Only the removal of the own query matters.
  }

  @Override
  public void queryFinished(ISearchQuery query) {
    // Only the removal of the own query matters.
  }
}
