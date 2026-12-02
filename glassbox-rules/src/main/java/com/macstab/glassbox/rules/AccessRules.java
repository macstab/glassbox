/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.rules;

/**
 * Which test classes may use an opened element. Empty lists do not restrict; deny wins over allow.
 *
 * @param testPackages patterns for allowed test packages
 * @param testClasses patterns for allowed simple names of test classes
 * @param denyTestPackages patterns for denied test packages
 * @param denyTestClasses patterns for denied simple names of test classes
 */
public record AccessRules(
    PatternList testPackages,
    PatternList testClasses,
    PatternList denyTestPackages,
    PatternList denyTestClasses) {

  /** Rules without any restriction. */
  public static final AccessRules UNRESTRICTED =
      new AccessRules(PatternList.EMPTY, PatternList.EMPTY, PatternList.EMPTY, PatternList.EMPTY);

  /**
   * Tells whether a test class is allowed by these rules.
   *
   * @param testClassName the binary name of the test class
   * @param context the placeholder values of the opened element
   * @return {@code true} if the test class may use the element
   */
  public boolean allows(String testClassName, PlaceholderContext context) {
    String packageName = Names.packageName(testClassName);
    String simpleName = Names.simpleName(testClassName);
    if (denyTestPackages.matchesAny(packageName, context)
        || denyTestClasses.matchesAny(simpleName, context)) {
      return false;
    }
    return (testPackages.isEmpty() || testPackages.matchesAny(packageName, context))
        && (testClasses.isEmpty() || testClasses.matchesAny(simpleName, context));
  }

  /**
   * Tells whether these rules restrict anything.
   *
   * @return {@code true} if all lists are empty
   */
  public boolean isUnrestricted() {
    return testPackages.isEmpty()
        && testClasses.isEmpty()
        && denyTestPackages.isEmpty()
        && denyTestClasses.isEmpty();
  }
}
