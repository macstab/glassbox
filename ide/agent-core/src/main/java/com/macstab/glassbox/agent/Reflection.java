/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.agent;

import java.lang.reflect.AccessibleObject;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

import org.jspecify.annotations.Nullable;

/**
 * Reflective access to no-argument methods and fields of compiler-internal objects (ECJ bindings,
 * javac symbols), with the found {@link Method} or {@link Field} cached per declaring class and
 * name: both agents probe the same handful of members on every access they see.
 *
 * <p>Cached by {@link Class}, not by name, because one JVM can run two compilers (javac and
 * nb-javac) that load classes of the same name from different class loaders; keying by name alone
 * would let a member found on one class loader's class be reused for the other's. Keying by Class
 * also avoids pinning class loaders: a {@link ClassValue} is cleared when its class is unloaded,
 * while a map keyed by the class's name would keep the class (and its loader) reachable forever.
 */
public final class Reflection {

  /** Methods found by name, per class; a miss is cached too. */
  private static final ClassValue<Map<String, Optional<Method>>> METHODS =
      new ClassValue<>() {
        @Override
        protected Map<String, Optional<Method>> computeValue(Class<?> type) {
          return new ConcurrentHashMap<>();
        }
      };

  /** Fields found by name, per class; a miss is cached too. */
  private static final ClassValue<Map<String, Optional<Field>>> FIELDS =
      new ClassValue<>() {
        @Override
        protected Map<String, Optional<Field>> computeValue(Class<?> type) {
          return new ConcurrentHashMap<>();
        }
      };

  private Reflection() {}

  /**
   * Invokes a no-argument method by name, walking up the class hierarchy for a declared one.
   *
   * @param target the receiver, or {@code null}
   * @param name the method's name
   * @return the result, or {@code null} if the target is {@code null}, no such method exists, or
   *     the call fails
   */
  public static @Nullable Object call(@Nullable Object target, String name) {
    if (target == null) {
      return null;
    }
    try {
      Method method = findMethod(target.getClass(), name);
      return method == null ? null : method.invoke(target);
    } catch (ReflectiveOperationException | RuntimeException e) {
      return null;
    }
  }

  /**
   * Reads a field by name, walking up the class hierarchy for a declared one.
   *
   * @param target the instance, or {@code null}
   * @param name the field's name
   * @return the value, or {@code null} if the target is {@code null}, no such field exists, or the
   *     read fails
   */
  public static @Nullable Object field(@Nullable Object target, String name) {
    if (target == null) {
      return null;
    }
    try {
      Field field = findField(target.getClass(), name);
      return field == null ? null : field.get(target);
    } catch (ReflectiveOperationException | RuntimeException e) {
      return null;
    }
  }

  private static @Nullable Method findMethod(Class<?> type, String name) {
    return METHODS.get(type).computeIfAbsent(name, n -> lookupMethod(type, n)).orElse(null);
  }

  private static Optional<Method> lookupMethod(Class<?> type, String name) {
    for (Class<?> current = type; current != null; current = current.getSuperclass()) {
      for (Method method : current.getDeclaredMethods()) {
        if (method.getName().equals(name) && method.getParameterCount() == 0) {
          return makeAccessible(method) ? Optional.of(method) : Optional.empty();
        }
      }
    }
    return Optional.empty();
  }

  private static @Nullable Field findField(Class<?> type, String name) {
    return FIELDS.get(type).computeIfAbsent(name, n -> lookupField(type, n)).orElse(null);
  }

  private static Optional<Field> lookupField(Class<?> type, String name) {
    for (Class<?> current = type; current != null; current = current.getSuperclass()) {
      try {
        Field field = current.getDeclaredField(name);
        return makeAccessible(field) ? Optional.of(field) : Optional.empty();
      } catch (NoSuchFieldException e) {
        // Try the superclass.
      }
    }
    return Optional.empty();
  }

  /**
   * Makes a member usable. A member of a module that does not open its package ({@code
   * InaccessibleObjectException}) stays out of reach on every later try, so the lookup caches it as
   * a miss instead of failing, uncached, each time.
   */
  private static boolean makeAccessible(AccessibleObject member) {
    try {
      member.setAccessible(true);
      return true;
    } catch (RuntimeException e) {
      return false;
    }
  }
}
