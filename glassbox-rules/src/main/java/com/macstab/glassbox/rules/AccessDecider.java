/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.rules;

import java.util.Locale;
import java.util.Set;

/**
 * Decides whether a test class may access an opened element in a given way.
 *
 * <p>Global rules from the {@link Policy} and the element's own rules apply together; the element
 * can only narrow the global rules.
 */
public final class AccessDecider {

  private AccessDecider() {}

  /**
   * Checks one access.
   *
   * @param testClassName the binary name of the accessing test class
   * @param target the opened element
   * @param spec the element's declaration
   * @param kind the kind of access
   * @param diagnostics where violations are reported
   * @return {@code true} if the access is allowed
   */
  public static boolean check(
      String testClassName,
      ElementInfo target,
      GlassBoxSpec spec,
      AccessKind kind,
      Diagnostics diagnostics) {
    return check(
        testClassName, target, spec.access(), spec.allow(), spec.deny(), kind, diagnostics);
  }

  /**
   * Checks one access against the project rules and the rules of the opened element.
   *
   * @param testClassName the binary name of the accessing test class
   * @param target the opened element
   * @param access the element's own access rules
   * @param allow the access kinds the element allows, empty for all
   * @param deny the access kinds the element denies
   * @param kind the kind of access
   * @param diagnostics where violations are reported
   * @return {@code true} if the access is allowed
   */
  public static boolean check(
      String testClassName,
      ElementInfo target,
      AccessRules access,
      Set<AccessKind> allow,
      Set<AccessKind> deny,
      AccessKind kind,
      Diagnostics diagnostics) {
    if (!checkTestClass(testClassName, target, diagnostics)) {
      return false;
    }
    PlaceholderContext context = PlaceholderContext.of(target, diagnostics.policy().moduleName());
    if (!access.allows(testClassName, context)) {
      diagnostics.report(
          RuleId.GB0202,
          target,
          "test class "
              + Names.sourceName(testClassName)
              + " is not allowed by the access rules of this @GlassBox");
      return false;
    }
    if (deny.contains(kind) || (!allow.isEmpty() && !allow.contains(kind))) {
      diagnostics.report(
          RuleId.GB0206,
          target,
          kind.name().toLowerCase(Locale.ROOT)
              + " access from "
              + Names.sourceName(testClassName)
              + " is not allowed (allow = "
              + allow
              + ", deny = "
              + deny
              + ")");
      return false;
    }
    return true;
  }

  /**
   * Checks the project's access rules for a test class.
   *
   * @param testClassName the binary name of the accessing test class
   * @param target the opened element
   * @param diagnostics where violations are reported
   * @return {@code true} if the project rules allow the test class
   */
  public static boolean checkTestClass(
      String testClassName, ElementInfo target, Diagnostics diagnostics) {
    Policy policy = diagnostics.policy();
    PlaceholderContext context = PlaceholderContext.of(target, policy.moduleName());
    if (!policy.access().allows(testClassName, context)) {
      diagnostics.report(
          RuleId.GB0202,
          target,
          "test class "
              + Names.sourceName(testClassName)
              + " is not allowed by the project's GlassBox access rules");
      return false;
    }
    return true;
  }
}
