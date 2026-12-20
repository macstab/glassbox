/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.rules;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;

import org.junit.jupiter.api.Test;

class LruMapsTest {

  @Test
  void dropsTheLeastRecentlyUsedEntryBeyondTheBound() {
    Map<String, Integer> map = LruMaps.bounded(2);
    map.put("a", 1);
    map.put("b", 2);
    map.get("a");

    map.put("c", 3);

    assertThat(map).containsOnlyKeys("a", "c");
  }
}
