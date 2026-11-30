/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.jdt;

import static org.assertj.core.api.Assertions.assertThat;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.Map;

import org.junit.jupiter.api.Test;

/** The reflective method and field lookups {@link JdtAccess} caches per class and name. */
class JdtAccessReflectionCacheTest {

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

    Object first = call(probe, "name");
    int sizeAfterFirst = cacheSize("METHODS");
    Object second = call(probe, "name");
    int sizeAfterSecond = cacheSize("METHODS");

    assertThat(first).isEqualTo("value");
    assertThat(second).isEqualTo("value");
    assertThat(sizeAfterSecond).isEqualTo(sizeAfterFirst);
  }

  @Test
  void aMissingMemberIsCachedTooAndKeepsReturningNull() throws Exception {
    Probe probe = new Probe();

    assertThat(call(probe, "doesNotExist")).isNull();
    int size = cacheSize("METHODS");
    assertThat(call(probe, "doesNotExist")).isNull();

    assertThat(cacheSize("METHODS")).isEqualTo(size);
  }

  private static Object call(Object target, String name) throws Exception {
    Method call = JdtAccess.class.getDeclaredMethod("call", Object.class, String.class);
    call.setAccessible(true);
    return call.invoke(null, target, name);
  }

  private static int cacheSize(String fieldName) throws Exception {
    Field field = JdtAccess.class.getDeclaredField(fieldName);
    field.setAccessible(true);
    return ((Map<?, ?>) field.get(null)).size();
  }
}
