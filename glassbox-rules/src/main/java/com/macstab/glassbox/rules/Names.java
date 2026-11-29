/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.rules;

/** Conversions between binary, internal and source names. */
public final class Names {

  private Names() {}

  /**
   * Converts an internal name ({@code com/acme/Outer$Inner}) to a binary name ({@code
   * com.acme.Outer$Inner}).
   *
   * @param internalName the JVM internal name
   * @return the binary name
   */
  public static String binaryName(String internalName) {
    return internalName.replace('/', '.');
  }

  /**
   * Converts a binary name to the name used in source code ({@code com.acme.Outer.Inner}).
   *
   * @param binaryName the binary name
   * @return the source name
   */
  public static String sourceName(String binaryName) {
    return binaryName.replace('$', '.');
  }

  /**
   * Returns the simple name of a binary type name: the part after the last {@code .} or {@code $}.
   *
   * @param binaryName the binary name
   * @return the simple name
   */
  public static String simpleName(String binaryName) {
    int cut = Math.max(binaryName.lastIndexOf('.'), binaryName.lastIndexOf('$'));
    return binaryName.substring(cut + 1);
  }

  /**
   * Returns the package of a binary type name.
   *
   * @param binaryName the binary name
   * @return the package, empty for the unnamed package
   */
  public static String packageName(String binaryName) {
    int dot = binaryName.lastIndexOf('.');
    return dot < 0 ? "" : binaryName.substring(0, dot);
  }
}
