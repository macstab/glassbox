/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.netbeans.hints;

import java.net.URI;

import org.netbeans.api.project.Project;
import org.netbeans.spi.project.FileOwnerQueryImplementation;
import org.openide.filesystems.FileObject;
import org.openide.filesystems.FileUtil;

/**
 * Test-only {@code FileOwnerQueryImplementation}, registered through {@code META-INF/services}:
 * while {@link #project} is set, it owns every file below its directory. Without it, no opinion.
 */
public final class OwnedFiles implements FileOwnerQueryImplementation {

  static volatile Project project;

  @Override
  public Project getOwner(URI file) {
    return null;
  }

  @Override
  public Project getOwner(FileObject file) {
    Project owner = project;
    return owner != null && FileUtil.isParentOf(owner.getProjectDirectory(), file) ? owner : null;
  }
}
