/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.netbeans.hints;

import java.net.URL;
import java.util.HashMap;
import java.util.Map;

import javax.swing.event.ChangeListener;

import org.netbeans.api.java.queries.SourceForBinaryQuery;
import org.netbeans.spi.java.queries.SourceForBinaryQueryImplementation;
import org.openide.filesystems.FileObject;

/**
 * Test-only {@code SourceForBinaryQueryImplementation}: lets a test say which source roots a
 * compiled output folder (a sibling module's {@code target/classes}) comes from. Answers {@code
 * null} (no opinion) for every root a test has not mapped. {@code HintTest} answers every other
 * root with an empty result, so this one has to be put in front of it in the lookup.
 */
public final class MappedSourceForBinaryQuery implements SourceForBinaryQueryImplementation {

  private final Map<String, FileObject[]> sources = new HashMap<>();

  void map(FileObject binaryRoot, FileObject... sourceRoots) {
    sources.put(binaryRoot.toURL().toString(), sourceRoots);
  }

  @Override
  public SourceForBinaryQuery.Result findSourceRoots(URL binaryRoot) {
    FileObject[] roots = sources.get(binaryRoot.toString());
    if (roots == null) {
      return null;
    }
    return new SourceForBinaryQuery.Result() {
      @Override
      public FileObject[] getRoots() {
        return roots;
      }

      @Override
      public void addChangeListener(ChangeListener listener) {}

      @Override
      public void removeChangeListener(ChangeListener listener) {}
    };
  }
}
