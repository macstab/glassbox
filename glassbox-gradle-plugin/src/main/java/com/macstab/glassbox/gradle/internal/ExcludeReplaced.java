/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.gradle.internal;

import java.io.File;
import java.util.HashSet;
import java.util.Set;

import org.gradle.api.file.FileCollection;
import org.gradle.api.specs.Spec;
import org.jspecify.annotations.Nullable;

/**
 * Keeps every classpath entry that {@code glassboxLibraries<Suite>} did not replace by an opened
 * copy. The list is read when the classpath is used, after the task ran. Serializable for the
 * configuration cache.
 *
 * <p>The answer is only kept once every list exists: a classpath resolved before {@code
 * glassboxLibraries<Suite>} ran sees no replacement, and that must not stick for the resolutions
 * after it ran.
 */
final class ExcludeReplaced implements Spec<File> {
  private final FileCollection replacements;
  private transient volatile @Nullable Set<File> resolved;

  ExcludeReplaced(FileCollection replacements) {
    this.replacements = replacements;
  }

  @Override
  public boolean isSatisfiedBy(File file) {
    Set<File> files = resolved;
    if (files == null) {
      Set<File> originals = new HashSet<>();
      boolean complete = true;
      for (File list : replacements) {
        complete &= list.isFile();
        originals.addAll(GlassBoxLibrariesTask.readPairs(list).keySet());
      }
      files = Set.copyOf(originals);
      if (complete) {
        resolved = files;
      }
    }
    return !files.contains(file);
  }
}
