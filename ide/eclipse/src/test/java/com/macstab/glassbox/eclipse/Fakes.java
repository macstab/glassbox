/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.eclipse;

import java.lang.reflect.Proxy;
import java.util.List;
import java.util.function.BiFunction;

/** Stand-ins for the Eclipse interfaces a test hands to the plugin, without a running Eclipse. */
final class Fakes {

  private Fakes() {}

  /**
   * An instance of {@code type} whose methods answer through {@code answers}, by method name and
   * arguments; it records the names of the methods called on it in {@code calls}.
   */
  static <T> T fake(
      Class<T> type, List<String> calls, BiFunction<String, Object[], Object> answers) {
    return type.cast(
        Proxy.newProxyInstance(
            Fakes.class.getClassLoader(),
            new Class<?>[] {type},
            (proxy, method, args) ->
                switch (method.getName()) {
                  case "hashCode" -> System.identityHashCode(proxy);
                  case "equals" -> proxy == args[0];
                  case "toString" -> type.getSimpleName();
                  default -> {
                    calls.add(method.getName());
                    yield answers.apply(method.getName(), args);
                  }
                }));
  }

  /** As {@link #fake(Class, List, BiFunction)}, without recording the calls. */
  static <T> T fake(Class<T> type, BiFunction<String, Object[], Object> answers) {
    return fake(type, new java.util.ArrayList<>(), answers);
  }

  /** The answer to a method the test does not expect to be called. */
  static Object unexpected(String method) {
    throw new UnsupportedOperationException(method);
  }
}
