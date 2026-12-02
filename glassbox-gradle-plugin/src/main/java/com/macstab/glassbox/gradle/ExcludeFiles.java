/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.gradle;

import java.io.File;
import java.util.Set;

import org.gradle.api.file.FileCollection;
import org.gradle.api.specs.Spec;
import org.jspecify.annotations.Nullable;

/**
 * Keeps every file that is not part of the main output. Serializable for the configuration cache.
 */
final class ExcludeFiles implements Spec<File> {
  private final FileCollection excluded;
  private transient @Nullable Set<File> resolved;

  ExcludeFiles(FileCollection excluded) {
    this.excluded = excluded;
  }

  @Override
  public boolean isSatisfiedBy(File file) {
    Set<File> files = resolved;
    if (files == null) {
      files = excluded.getFiles();
      resolved = files;
    }
    return !files.contains(file);
  }
}
