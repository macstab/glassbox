/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.netbeans.hints;

import java.net.URL;

import org.netbeans.spi.java.queries.UnitTestForSourceQueryImplementation;
import org.openide.filesystems.FileObject;

/**
 * Test-only project query, registered through {@code META-INF/services}: while {@link #allTest} is
 * set, every source root is a test root. Without it, no opinion.
 */
public final class QueriedTestRoots implements UnitTestForSourceQueryImplementation {

  static volatile boolean allTest;

  @Override
  public URL findUnitTest(FileObject source) {
    return null;
  }

  @Override
  public URL findSource(FileObject unitTest) {
    return allTest ? unitTest.toURL() : null;
  }
}
