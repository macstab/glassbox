/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.eclipse;

import java.util.Arrays;
import java.util.Comparator;
import java.util.function.Supplier;

import org.eclipse.core.resources.IFile;
import org.eclipse.jface.viewers.ITreeContentProvider;
import org.eclipse.jface.viewers.LabelProvider;
import org.eclipse.jface.viewers.TableViewer;
import org.eclipse.jface.viewers.TreeViewer;
import org.eclipse.jface.viewers.Viewer;
import org.eclipse.search.ui.text.AbstractTextSearchResult;
import org.eclipse.search.ui.text.AbstractTextSearchViewPage;
import org.eclipse.search.ui.text.Match;
import org.eclipse.ui.PartInitException;

/**
 * The page of the Search view for {@link UsesSearchResult}: the test files, each with its uses.
 * Opening a use, the next and previous match and the rerun are the Search view's own.
 */
public class UsesSearchPage extends AbstractTextSearchViewPage {

  private static final Match[] NONE = new Match[0];

  /** Creates the page; Eclipse instantiates it from {@code plugin.xml}. */
  public UsesSearchPage() {
    super(FLAG_LAYOUT_TREE);
  }

  @Override
  protected void elementsChanged(Object[] objects) {
    getViewer().refresh();
  }

  @Override
  protected void clear() {
    getViewer().refresh();
  }

  @Override
  protected void configureTreeViewer(TreeViewer viewer) {
    viewer.setContentProvider(new Files(this::getInput));
    viewer.setLabelProvider(new Labels(this::getInput));
  }

  @Override
  protected void configureTableViewer(TableViewer viewer) {
    throw new UnsupportedOperationException("the uses are shown as a tree of files");
  }

  /** A use is its own match; a test file row has none, as the Search view's file results do. */
  @Override
  public Match[] getDisplayedMatches(Object element) {
    return element instanceof Match match ? new Match[] {match} : NONE;
  }

  @Override
  public int getDisplayedMatchCount(Object element) {
    return element instanceof Match ? 1 : 0;
  }

  @Override
  protected void showMatch(Match match, int offset, int length, boolean activate)
      throws PartInitException {
    openAndSelect(getSite().getPage(), (IFile) match.getElement(), offset, length, activate);
  }

  /** The test files at the top, sorted by path, the uses of a file below it. */
  static final class Files implements ITreeContentProvider {

    private final Supplier<AbstractTextSearchResult> result;

    Files(Supplier<AbstractTextSearchResult> result) {
      this.result = result;
    }

    @Override
    public Object[] getElements(Object input) {
      Object[] files = ((AbstractTextSearchResult) input).getElements();
      // The result keeps its files in a hash map: the order would change as files are added.
      Arrays.sort(files, Comparator.comparing(file -> ((IFile) file).getFullPath().toString()));
      return files;
    }

    @Override
    public Object[] getChildren(Object parent) {
      return result.get().getMatches(parent);
    }

    @Override
    public Object getParent(Object element) {
      return element instanceof Match match ? match.getElement() : null;
    }

    @Override
    public boolean hasChildren(Object element) {
      return element instanceof IFile;
    }

    @Override
    public void inputChanged(Viewer viewer, Object oldInput, Object newInput) {
      // The elements are read from the result on demand.
    }
  }

  /** A file by its name and folder with its number of uses, a use by its line. */
  static final class Labels extends LabelProvider {

    private final Supplier<AbstractTextSearchResult> result;

    Labels(Supplier<AbstractTextSearchResult> result) {
      this.result = result;
    }

    @Override
    public String getText(Object element) {
      if (element instanceof IFile file) {
        int uses = result.get().getMatchCount(file);
        return file.getName()
            + " - "
            + file.getParent().getFullPath()
            + " ("
            + (uses == 1 ? "1 use" : uses + " uses")
            + ")";
      }
      UsesMatch use = (UsesMatch) element;
      return use.line() + ": " + use.text();
    }
  }
}
