/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.rules;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/** The bounded process-wide caches of an IDE session. */
final class LruMaps {

  private LruMaps() {}

  /**
   * A thread-safe map that keeps at most {@code maxEntries} entries and drops the least recently
   * used one first.
   *
   * @param maxEntries the bound
   * @param <K> the key type
   * @param <V> the value type
   * @return the empty map
   */
  static <K, V> Map<K, V> bounded(int maxEntries) {
    return Collections.synchronizedMap(
        new LinkedHashMap<>(16, 0.75f, true) {
          @Override
          protected boolean removeEldestEntry(Map.Entry<K, V> eldest) {
            return size() > maxEntries;
          }
        });
  }
}
