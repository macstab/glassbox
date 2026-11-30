/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.agent;

import static org.assertj.core.api.Assertions.assertThat;

import java.lang.reflect.Field;
import java.util.Map;

import org.junit.jupiter.api.Test;

/** The cached reflective method and field lookups {@link Reflection} probes repeatedly. */
class ReflectionTest {

  @SuppressWarnings("unused")
  private static final class Probe {
    private final String name = "value";

    private String name() {
      return name;
    }
  }

  @Test
  void repeatedLookupsOfTheSameClassAndNameReuseTheCachedMember() throws Exception {
    Probe probe = new Probe();

    Object first = Reflection.call(probe, "name");
    int sizeAfterFirst = cacheSize("METHODS");
    Object second = Reflection.call(probe, "name");
    int sizeAfterSecond = cacheSize("METHODS");

    assertThat(first).isEqualTo("value");
    assertThat(second).isEqualTo("value");
    assertThat(sizeAfterSecond).isEqualTo(sizeAfterFirst);
  }

  @Test
  void aMissingMemberIsCachedTooAndKeepsReturningNull() throws Exception {
    Probe probe = new Probe();

    assertThat(Reflection.call(probe, "doesNotExist")).isNull();
    int size = cacheSize("METHODS");
    assertThat(Reflection.call(probe, "doesNotExist")).isNull();

    assertThat(cacheSize("METHODS")).isEqualTo(size);
  }

  @Test
  void aFieldIsReadByName() {
    Probe probe = new Probe();

    assertThat(Reflection.field(probe, "name")).isEqualTo("value");
    assertThat(Reflection.field(probe, "doesNotExist")).isNull();
  }

  @Test
  void aNullTargetYieldsNullWithoutFailing() {
    assertThat(Reflection.call(null, "name")).isNull();
    assertThat(Reflection.field(null, "name")).isNull();
  }

  private static int cacheSize(String fieldName) throws Exception {
    Field field = Reflection.class.getDeclaredField(fieldName);
    field.setAccessible(true);
    return ((Map<?, ?>) field.get(null)).size();
  }
}
