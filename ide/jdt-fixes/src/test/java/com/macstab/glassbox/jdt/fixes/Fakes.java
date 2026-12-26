/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.jdt.fixes;

import java.lang.reflect.Proxy;
import java.util.HashMap;
import java.util.Map;

/**
 * Stand-ins for the Eclipse Java model's interfaces, which need a running workspace otherwise: each
 * method named in the answers returns its answer, every other one {@code null}, {@code false} or
 * zero.
 */
final class Fakes {

  private Fakes() {}

  /**
   * An answer that throws instead of returning.
   *
   * @param exception what the method throws
   */
  record Throws(Exception exception) {}

  /**
   * A stand-in for {@code type}.
   *
   * @param type the interface
   * @param answers method name, answer, ... pairs
   * @return the stand-in
   */
  static <T> T fake(Class<T> type, Object... answers) {
    Map<String, Object> byName = new HashMap<>();
    for (int i = 0; i < answers.length; i += 2) {
      byName.put((String) answers[i], answers[i + 1]);
    }
    return type.cast(
        Proxy.newProxyInstance(
            type.getClassLoader(),
            new Class<?>[] {type},
            (proxy, method, args) -> {
              if (byName.containsKey(method.getName())) {
                Object answer = byName.get(method.getName());
                if (answer instanceof Throws thrown) {
                  throw thrown.exception();
                }
                return answer;
              }
              return switch (method.getName()) {
                case "equals" -> proxy == args[0];
                case "hashCode" -> System.identityHashCode(proxy);
                case "toString" -> type.getSimpleName();
                default -> defaultValue(method.getReturnType());
              };
            }));
  }

  private static Object defaultValue(Class<?> type) {
    if (type == boolean.class) {
      return false;
    }
    if (type == int.class) {
      return 0;
    }
    return null;
  }
}
