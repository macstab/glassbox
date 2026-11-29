/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.rules;

import java.util.ArrayList;
import java.util.List;

/** Converts JVM descriptors to Java source notation. */
public final class Descriptors {

  private Descriptors() {}

  /**
   * Converts a field descriptor to a Java type, for example {@code [Ljava/lang/String;} to {@code
   * java.lang.String[]}.
   *
   * @param descriptor a field descriptor
   * @return the Java type
   * @throws IllegalArgumentException if the descriptor is malformed
   */
  public static String toJavaType(String descriptor) {
    int[] position = {0};
    String type = readType(descriptor, position);
    if (position[0] != descriptor.length()) {
      throw new IllegalArgumentException("Malformed field descriptor: " + descriptor);
    }
    return type;
  }

  /**
   * Converts the parameter part of a method descriptor to a comma-separated list of Java types, for
   * example {@code (Ljava/lang/String;I)V} to {@code java.lang.String, int}.
   *
   * @param methodDescriptor a method descriptor
   * @return the parameter types
   * @throws IllegalArgumentException if the descriptor is malformed
   */
  public static String toJavaParameters(String methodDescriptor) {
    return String.join(", ", parameterTypes(methodDescriptor));
  }

  /**
   * Returns the parameter types of a method descriptor in Java notation.
   *
   * @param methodDescriptor a method descriptor
   * @return the parameter types
   * @throws IllegalArgumentException if the descriptor is malformed
   */
  public static List<String> parameterTypes(String methodDescriptor) {
    if (methodDescriptor.isEmpty() || methodDescriptor.charAt(0) != '(') {
      throw new IllegalArgumentException("Malformed method descriptor: " + methodDescriptor);
    }
    List<String> types = new ArrayList<>();
    int[] position = {1};
    while (position[0] < methodDescriptor.length() && methodDescriptor.charAt(position[0]) != ')') {
      types.add(readType(methodDescriptor, position));
    }
    if (position[0] >= methodDescriptor.length()) {
      throw new IllegalArgumentException("Malformed method descriptor: " + methodDescriptor);
    }
    return types;
  }

  private static String readType(String descriptor, int[] position) {
    if (position[0] >= descriptor.length()) {
      throw new IllegalArgumentException("Malformed descriptor: " + descriptor);
    }
    char c = descriptor.charAt(position[0]++);
    return switch (c) {
      case 'Z' -> "boolean";
      case 'B' -> "byte";
      case 'C' -> "char";
      case 'S' -> "short";
      case 'I' -> "int";
      case 'J' -> "long";
      case 'F' -> "float";
      case 'D' -> "double";
      case 'V' -> "void";
      case '[' -> readType(descriptor, position) + "[]";
      case 'L' -> {
        int end = descriptor.indexOf(';', position[0]);
        if (end < 0) {
          throw new IllegalArgumentException("Malformed descriptor: " + descriptor);
        }
        String name = descriptor.substring(position[0], end);
        position[0] = end + 1;
        yield Names.sourceName(Names.binaryName(name));
      }
      default -> throw new IllegalArgumentException("Malformed descriptor: " + descriptor);
    };
  }
}
