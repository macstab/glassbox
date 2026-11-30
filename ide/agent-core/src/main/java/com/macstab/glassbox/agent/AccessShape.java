/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.agent;

import java.util.List;
import java.util.function.BooleanSupplier;
import java.util.function.UnaryOperator;
import java.util.regex.Pattern;

import org.jspecify.annotations.Nullable;

import com.macstab.glassbox.rules.Visibility;

/**
 * The shape of an access decision that does not depend on the compiler: whether a visibility
 * reaches an accessing type, whether one type is nested in a subclass of another, and the outermost
 * type of a nesting. Each agent supplies its own binding or symbol as {@code T} and the traversal
 * functions ({@code enclosingType}, {@code superclass}) that read it.
 */
public final class AccessShape {

  private AccessShape() {}

  /**
   * Tells whether a visibility reaches the accessing type.
   *
   * @param visibility the member's or type's visibility
   * @param samePackage whether the accessing type is in the same package as the declaring one
   * @param subclass whether the accessing type is, or is nested in, a subclass of the declaring
   *     one; evaluated only where it matters ({@code PROTECTED})
   * @return {@code true} if the access is reachable
   */
  public static boolean reachable(
      Visibility visibility, boolean samePackage, BooleanSupplier subclass) {
    return switch (visibility) {
      case PUBLIC -> true;
      case PACKAGE -> samePackage;
      case PROTECTED -> samePackage || subclass.getAsBoolean();
      case PRIVATE -> false;
    };
  }

  /**
   * Tells whether the accessing type, or a type it is nested in, extends the declaring type.
   *
   * @param <T> the compiler's binding or symbol type
   * @param accessing the accessing type
   * @param declaring the declaring type
   * @param enclosingType the type a nested type is enclosed in, {@code null} for a top-level type
   * @param superclass the direct superclass, {@code null} if there is none
   * @param qualifiedName a name that identifies a type uniquely, for comparison
   * @return {@code true} if {@code accessing} is a subclass of {@code declaring}
   */
  public static <T> boolean isSubclass(
      T accessing,
      T declaring,
      UnaryOperator<T> enclosingType,
      UnaryOperator<T> superclass,
      java.util.function.Function<T, @Nullable String> qualifiedName) {
    String target = qualifiedName.apply(declaring);
    if (target == null) {
      return false;
    }
    for (T current = accessing; current != null; current = enclosingType.apply(current)) {
      for (T type = current; type != null; type = superclass.apply(type)) {
        if (target.equals(qualifiedName.apply(type))) {
          return true;
        }
      }
    }
    return false;
  }

  /**
   * Returns the outermost type a (possibly nested) type is enclosed in, or the type itself.
   *
   * @param <T> the compiler's binding or symbol type
   * @param type the type
   * @param enclosingType the type a nested type is enclosed in, {@code null} for a top-level type
   * @return the outermost type
   */
  public static <T> T outermost(T type, UnaryOperator<T> enclosingType) {
    T current = type;
    for (T enclosing = enclosingType.apply(current);
        enclosing != null;
        enclosing = enclosingType.apply(current)) {
      current = enclosing;
    }
    return current;
  }

  /**
   * Tells whether a name matches one of the patterns of a {@code @GlassBox}/{@code @GlassBoxFor}
   * selector.
   *
   * @param patterns the patterns
   * @param name the name, or {@code null} if it could not be read
   * @return {@code true} if a pattern matches
   */
  public static boolean matches(List<Pattern> patterns, @Nullable String name) {
    return name != null && patterns.stream().anyMatch(p -> p.matcher(name).matches());
  }
}
