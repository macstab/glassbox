/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.rules;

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
    if (!spec.access().allows(testClassName, context)) {
      diagnostics.report(
          RuleId.GB0202,
          target,
          "test class "
              + Names.sourceName(testClassName)
              + " is not allowed by the access rules of this @GlassBox");
      return false;
    }
    if (spec.deny().contains(kind) || (!spec.allow().isEmpty() && !spec.allow().contains(kind))) {
      diagnostics.report(
          RuleId.GB0206,
          target,
          kind.name().toLowerCase(java.util.Locale.ROOT)
              + " access from "
              + Names.sourceName(testClassName)
              + " is not allowed (allow = "
              + spec.allow()
              + ", deny = "
              + spec.deny()
              + ")");
      return false;
    }
    return true;
  }
}
