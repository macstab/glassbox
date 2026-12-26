/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.netbeans;

import java.io.File;

import org.openide.modules.InstalledFileLocator;

/**
 * Test-only {@link InstalledFileLocator}, registered through {@code META-INF/services}: finds the
 * module's javac agent at {@link #jar} while that is set. Without it, no file.
 */
public final class LocatedAgent extends InstalledFileLocator {

  static volatile File jar;

  @Override
  public File locate(String relativePath, String codeNameBase, boolean localized) {
    return "modules/ext/glassbox-javac-agent.jar".equals(relativePath)
            && "com.macstab.glassbox.netbeans".equals(codeNameBase)
        ? jar
        : null;
  }
}
