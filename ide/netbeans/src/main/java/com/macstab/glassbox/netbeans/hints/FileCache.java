/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.netbeans.hints;

import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

import org.jspecify.annotations.Nullable;
import org.openide.filesystems.FileObject;

/**
 * A bounded cache of one value per file and file version: the least recently used entry goes when
 * the bound is exceeded, and the entries of files that no longer exist go with every {@link #put}
 * and {@link #prune}. Meant for small, derived results; a value must not refer to its file, or to
 * anything that does, beyond what the bound allows.
 *
 * @param <V> the cached value
 */
final class FileCache<V> {

  private record Entry<V>(Object version, V value) {}

  private final int bound;
  private final Map<FileObject, Entry<V>> entries = new LinkedHashMap<>(16, 0.75f, true);

  FileCache(int bound) {
    this.bound = bound;
  }

  /**
   * The value cached for a file, if it was cached for this version of it.
   *
   * @param file the file
   * @param version what changes with the file's content, such as its size and time stamp
   * @return the value, or {@code null}
   */
  synchronized @Nullable V get(FileObject file, Object version) {
    Entry<V> entry = entries.get(file);
    return entry != null && Objects.equals(entry.version(), version) ? entry.value() : null;
  }

  /**
   * Caches a value for a file version, replacing the earlier one.
   *
   * @param file the file
   * @param version what changes with the file's content
   * @param value the value
   */
  synchronized void put(FileObject file, Object version, V value) {
    entries.put(file, new Entry<>(version, value));
    prune();
    for (Iterator<FileObject> files = entries.keySet().iterator();
        entries.size() > bound && files.hasNext(); ) {
      files.next();
      files.remove();
    }
  }

  /** Drops the entries of files that no longer exist. */
  synchronized void prune() {
    entries.keySet().removeIf(file -> !file.isValid());
  }

  /** Whether a file has an entry, of whatever version. */
  synchronized boolean contains(FileObject file) {
    return entries.containsKey(file);
  }

  /** How many files have an entry. */
  synchronized int size() {
    return entries.size();
  }
}
