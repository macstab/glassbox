/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.jdt;

import static org.assertj.core.api.Assertions.assertThat;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.Test;

/**
 * The storage {@link JdtHook#nestmate} reads through {@link JdtAccess#isAllowedPair}: it must not
 * keep a binding reachable by its value, and compiler threads must be able to read and write it
 * concurrently.
 */
class JdtAccessAllowedPairsTest {

  /** A fake binding with a {@code constantPoolName()}, the only method {@code binaryName} reads. */
  private record FakeBinding(String name) {
    @SuppressWarnings("unused")
    String constantPoolName() {
      return name;
    }
  }

  @Test
  void theStoredValueIsTheDeclaringTypesNameNotTheBinding() throws Exception {
    Object accessing = new Object();
    FakeBinding declaringAtStoreTime = new FakeBinding("com/acme/Lib");
    putAllowed(accessing, declaringAtStoreTime);

    Set<String> owners = allowedPairsOf(accessing);

    // Only the name was kept: a binding with the same name but a different identity still matches.
    assertThat(owners).containsExactly("com.acme.Lib");
    FakeBinding sameNameDifferentInstance = new FakeBinding("com/acme/Lib");
    assertThat(JdtAccess.isAllowedPair(accessing, sameNameDifferentInstance)).isTrue();
    assertThat(JdtAccess.isAllowedPair(accessing, new FakeBinding("com/acme/Other"))).isFalse();
  }

  @Test
  void concurrentReadsAndWritesOfTheSameAccessingTypeDoNotFail() throws Exception {
    Object accessing = new Object();
    int threads = 8;
    ExecutorService pool = Executors.newFixedThreadPool(threads);
    AtomicReference<Throwable> failure = new AtomicReference<>();
    try {
      for (int t = 0; t < threads; t++) {
        int id = t;
        pool.submit(() -> {
          try {
            for (int i = 0; i < 2000; i++) {
              putAllowed(accessing, new FakeBinding("com/acme/Lib" + (id % 3)));
              JdtAccess.isAllowedPair(accessing, new FakeBinding("com/acme/Lib" + (id % 3)));
            }
          } catch (Throwable e) {
            failure.set(e);
          }
        });
      }
    } finally {
      pool.shutdown();
      assertThat(pool.awaitTermination(30, TimeUnit.SECONDS)).isTrue();
    }
    assertThat(failure.get()).isNull();
  }

  /** Adds an entry the way {@link JdtAccess#allows} does, through the real {@code binaryName}. */
  private static void putAllowed(Object accessing, Object declaring) throws Exception {
    Method binaryName = JdtBindings.class.getDeclaredMethod("binaryName", Object.class);
    binaryName.setAccessible(true);
    String name = (String) binaryName.invoke(null, declaring);
    Field field = JdtAccess.class.getDeclaredField("ALLOWED_PAIRS");
    field.setAccessible(true);
    @SuppressWarnings("unchecked")
    Map<Object, Set<String>> pairs = (Map<Object, Set<String>>) field.get(null);
    pairs
        .computeIfAbsent(accessing, k -> java.util.concurrent.ConcurrentHashMap.newKeySet())
        .add(name);
  }

  @SuppressWarnings("unchecked")
  private static Set<String> allowedPairsOf(Object accessing) throws Exception {
    Field field = JdtAccess.class.getDeclaredField("ALLOWED_PAIRS");
    field.setAccessible(true);
    Map<Object, Set<String>> pairs = (Map<Object, Set<String>>) field.get(null);
    return pairs.get(accessing);
  }
}
