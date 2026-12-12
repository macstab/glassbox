/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.rules;

/**
 * GB0212 for the source code of main code: GlassBox's test API ({@code com.macstab.glassbox.api},
 * {@code @GlassBoxFor} among it) is for test code only; in main code it would ship with the product
 * and open nothing. One place for what counts as the test API and for the words, so the compiler
 * plugin and the IDE plugins say the same.
 */
public final class TestApi {

  /** The package of the test API. */
  public static final String PACKAGE = "com.macstab.glassbox.api";

  private TestApi() {}

  /**
   * What GB0212 says about a use of the test API in main code; follows the type's name.
   *
   * @return the explanation
   */
  public static String message() {
    return "is GlassBox's test API; use it in test code only, main code ships with the product";
  }

  /**
   * Tells whether a type belongs to the test API.
   *
   * @param qualifiedName the type's qualified name, a nested type's included
   * @return {@code true} for a type of {@link #PACKAGE}
   */
  public static boolean isTestApi(String qualifiedName) {
    return qualifiedName.startsWith(PACKAGE + ".");
  }

  /**
   * The finding for a use of the test API in main code, as the build reports it.
   *
   * @param qualifiedName the used type's qualified name
   * @return the formatted diagnostic, {@code [GB0212] <name>: <message>}
   */
  public static String format(String qualifiedName) {
    return new Diagnostic(RuleId.GB0212, Severity.ERROR, qualifiedName, message()).format();
  }
}
