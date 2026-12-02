/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.gradle;

import java.io.File;
import java.util.LinkedHashSet;
import java.util.Set;

import org.gradle.api.file.FileCollection;
import org.gradle.api.specs.Spec;
import org.jspecify.annotations.Nullable;

/**
 * Keeps every classpath entry that {@code glassboxLibraries<Suite>} did not replace by an opened
 * copy. The list is read when the classpath is used, after the task ran. Serializable for the
 * configuration cache.
 */
final class ExcludeReplaced implements Spec<File> {
  private final FileCollection replacements;
  private transient @Nullable Set<File> resolved;

  ExcludeReplaced(FileCollection replacements) {
    this.replacements = replacements;
  }

  @Override
  public boolean isSatisfiedBy(File file) {
    Set<File> files = resolved;
    if (files == null) {
      files = new LinkedHashSet<>();
      for (File list : replacements) {
        files.addAll(GlassBoxLibrariesTask.read(list, true));
      }
      resolved = files;
    }
    return !files.contains(file);
  }
}
