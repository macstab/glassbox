/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.eclipse;

import org.eclipse.core.resources.IFile;
import org.eclipse.jdt.ui.ISharedImages;
import org.eclipse.jdt.ui.JavaUI;
import org.eclipse.jface.resource.ImageDescriptor;
import org.eclipse.search.ui.ISearchQuery;
import org.eclipse.search.ui.text.AbstractTextSearchResult;
import org.eclipse.search.ui.text.IEditorMatchAdapter;
import org.eclipse.search.ui.text.IFileMatchAdapter;
import org.eclipse.search.ui.text.Match;
import org.eclipse.ui.IEditorPart;
import org.eclipse.ui.IFileEditorInput;

/**
 * The uses in test files of an opened member, as the Search view shows them: one {@link UsesMatch}
 * per use, whose element is the test file.
 */
final class UsesSearchResult extends AbstractTextSearchResult
    implements IFileMatchAdapter, IEditorMatchAdapter {

  private static final Match[] NONE = new Match[0];

  private final UsesSearchQuery query;

  UsesSearchResult(UsesSearchQuery query) {
    this.query = query;
  }

  @Override
  public String getLabel() {
    return query.getLabel();
  }

  @Override
  public String getTooltip() {
    return getLabel();
  }

  @Override
  public ImageDescriptor getImageDescriptor() {
    return JavaUI.getSharedImages().getImageDescriptor(ISharedImages.IMG_OBJS_CUNIT);
  }

  @Override
  public ISearchQuery getQuery() {
    return query;
  }

  @Override
  public IEditorMatchAdapter getEditorMatchAdapter() {
    return this;
  }

  @Override
  public IFileMatchAdapter getFileMatchAdapter() {
    return this;
  }

  @Override
  public Match[] computeContainedMatches(AbstractTextSearchResult result, IFile file) {
    return result.getMatches(file);
  }

  @Override
  public IFile getFile(Object element) {
    return element instanceof IFile file ? file : null;
  }

  @Override
  public boolean isShownInEditor(Match match, IEditorPart editor) {
    return editor.getEditorInput() instanceof IFileEditorInput input
        && input.getFile().equals(match.getElement());
  }

  @Override
  public Match[] computeContainedMatches(AbstractTextSearchResult result, IEditorPart editor) {
    return editor.getEditorInput() instanceof IFileEditorInput input
        ? result.getMatches(input.getFile())
        : NONE;
  }
}
