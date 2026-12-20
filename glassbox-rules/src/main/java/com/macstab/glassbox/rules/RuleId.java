/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.rules;

import java.util.Locale;

/**
 * Stable identifiers of all GlassBox diagnostics.
 *
 * <p>The identifiers are part of the public contract: reports, SARIF output, accepted conflicts,
 * IDE plugins and the documentation refer to them. They are never reused for another meaning.
 */
public enum RuleId {
  /** The annotated element cannot be opened (enum constructor, local or anonymous class, …). */
  GB0101(Severity.ERROR, "unsupported target"),
  /** The element is already at least as visible as requested. */
  GB0102(Severity.WARN, "already visible"),
  /** An attribute has an invalid value. */
  GB0103(Severity.ERROR, "invalid attribute value"),
  /** Attributes are combined in an invalid or redundant way. */
  GB0104(Severity.ERROR, "invalid attribute combination"),
  /** A regular expression does not compile. */
  GB0105(Severity.ERROR, "invalid regular expression"),
  /** The target is denied by the policy. */
  GB0106(Severity.ERROR, "target denied"),
  /** The member is denied by a name or type rule. */
  GB0107(Severity.ERROR, "member denied"),
  /** {@code @GlassBoxAudit} data required by the policy is missing. */
  GB0108(Severity.ERROR, "audit data missing"),
  /** The risk level is above the allowed maximum. */
  GB0109(Severity.ERROR, "risk too high"),
  /** A conflict is accepted without a reason. */
  GB0110(Severity.ERROR, "accept without reason"),
  /** A type is opened, but its implicit constructor keeps the original visibility. */
  GB0111(Severity.INFO, "implicit constructor not opened"),
  /** The reason of a declaration is missing or blank. */
  GB0112(Severity.ERROR, "reason required"),
  /** An attribute the policy requires ({@code requiredAttributes}, such as until) is missing. */
  GB0113(Severity.ERROR, "required attribute missing"),
  /** An opened member is accessed from a test class without a declaration. */
  GB0201(Severity.ERROR, "undeclared access"),
  /** The test class or package is not allowed to access the element. */
  GB0202(Severity.ERROR, "test not allowed"),
  /** A pattern matches no member. */
  GB0203(Severity.ERROR, "pattern matches nothing"),
  /** The type cannot be opened. */
  GB0204(Severity.ERROR, "type cannot be opened"),
  /** An attribute value is not a literal. */
  GB0205(Severity.ERROR, "attribute not a literal"),
  /** The access kind is denied. */
  GB0206(Severity.ERROR, "access kind denied"),
  /** The member is declared in a superclass. */
  GB0207(Severity.ERROR, "member in superclass"),
  /** A type name is ambiguous. */
  GB0208(Severity.ERROR, "ambiguous type name"),
  /** The test API ({@code com.macstab.glassbox.api}) is used by main code or ships with it. */
  GB0212(Severity.ERROR, "test API outside test code"),
  /** A Quarkus test class accesses an opened member; Quarkus loads the original classes. */
  GB0213(Severity.ERROR, "opened member in Quarkus test"),
  /** Opening a method changes virtual dispatch. */
  GB0301(Severity.ERROR, "dispatch conflict"),
  /** The element or its class carries a framework annotation. */
  GB0302(Severity.ERROR, "framework conflict"),
  /** The class-file version is not supported. */
  GB0303(Severity.ERROR, "unsupported class-file version"),
  /** A jar signature was removed from the test copy. */
  GB0304(Severity.WARN, "signature removed"),
  /** A subclass would override an opened final method; the JVM refuses to load it. */
  GB0305(Severity.ERROR, "final method override"),
  /** A class outside the output could not be read and is treated as not found. */
  GB0306(Severity.WARN, "class not read"),
  /** The element is not used by any test. */
  GB0501(Severity.NONE, "unused"),
  /** The element expired. */
  GB0502(Severity.ERROR, "expired"),
  /** A budget is exceeded. */
  GB0503(Severity.ERROR, "budget exceeded"),
  /** The baseline is exceeded. */
  GB0504(Severity.ERROR, "baseline exceeded"),
  /** An opened class leaked into a produced artifact. */
  GB0601(Severity.ERROR, "leak detected"),
  /** Leak verification is disabled. */
  GB0602(Severity.WARN, "leak verification disabled"),
  /**
   * An artifact is not a zip-based archive, or a class file inside an archive cannot be read, so it
   * was not checked for leaks.
   */
  GB0603(Severity.WARN, "artifact not checked"),
  /**
   * An archive packs another version of an opened library class than the tests use, with wider
   * access than the test version: probably the library at another version, possibly an opened copy
   * a post-processor rewrote.
   */
  GB0604(Severity.WARN, "another version of a class than the tests use");

  private final Severity defaultSeverity;
  private final String title;

  RuleId(Severity defaultSeverity, String title) {
    this.defaultSeverity = defaultSeverity;
    this.title = title;
  }

  /**
   * Returns the severity used when the policy does not override it.
   *
   * @return the default severity
   */
  public Severity defaultSeverity() {
    return defaultSeverity;
  }

  /**
   * Returns a short title for reports.
   *
   * @return the title
   */
  public String title() {
    return title;
  }

  /**
   * Returns the documentation path of this rule, for example {@code rules/gb0101}.
   *
   * @return the relative documentation path
   */
  public String docPath() {
    return "rules/" + name().toLowerCase(Locale.ROOT);
  }
}
