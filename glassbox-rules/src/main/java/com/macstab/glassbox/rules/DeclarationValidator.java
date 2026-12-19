/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.rules;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import org.jspecify.annotations.Nullable;

/**
 * Validates {@code @GlassBox} declarations against the language rules and the policy.
 *
 * <p>The same checks run in the javac plugin (reported at the source line) and in the transformer
 * (defense in depth, for builds without the javac plugin).
 */
public final class DeclarationValidator {

  private DeclarationValidator() {}

  /**
   * Validates a declaration.
   *
   * @param element the annotated element
   * @param spec the parsed annotation
   * @param diagnostics where findings are reported; its policy is applied
   * @return {@code true} if the element may be opened, {@code false} if it must stay unchanged
   */
  public static boolean validate(ElementInfo element, GlassBoxSpec spec, Diagnostics diagnostics) {
    Policy policy = diagnostics.policy();
    Optional<String> unsupported = unsupportedReason(element);
    if (unsupported.isPresent()) {
      diagnostics.report(RuleId.GB0101, element, unsupported.get());
      return false;
    }
    boolean openable = true;
    if (!element.kind().isType() && spec.selectsMembers()) {
      diagnostics.report(
          RuleId.GB0104,
          element,
          "all, fields, methods, constructors and types only apply to a @GlassBox on a type");
    }
    if (!element.kind().isType() && spec.unseal()) {
      diagnostics.report(
          RuleId.GB0104, element, "unseal only applies to a @GlassBox on a sealed type");
    }
    if (element.isTopLevelType() && spec.visibility() == Visibility.PROTECTED) {
      diagnostics.report(
          RuleId.GB0103,
          element,
          "a top-level type cannot be protected; use GlassBox.PACKAGE or GlassBox.PUBLIC");
      openable = false;
    }
    boolean reasonReported = false;
    if (!spec.accept().isEmpty()) {
      if (spec.reason().isBlank()) {
        diagnostics.report(
            RuleId.GB0110,
            element,
            "accept = " + spec.accept() + " requires a reason in @GlassBox(\"...\")");
        reasonReported = true;
      }
    }
    if (spec.reason().isBlank() && !reasonReported) {
      diagnostics.report(
          RuleId.GB0112,
          element,
          "a reason is required: write @GlassBox(\"why the test needs this\")");
    }
    if (policy.requires("until") && spec.until().isEmpty()) {
      diagnostics.report(
          RuleId.GB0113, element, "the project's GlassBox policy requires a version in until");
    }
    if (!checkTargetAllowed(element, diagnostics)) {
      return false;
    }
    if (!element.kind().isType() && !checkMemberAllowed(element, diagnostics)) {
      return false;
    }
    if (spec.until().isPresent()
        && !policy.projectVersion().isBlank()
        && Version.parseProject(policy.projectVersion()).isEmpty()) {
      diagnostics.reportAtMost(
          RuleId.GB0502,
          Severity.WARN,
          element.displayName(),
          "the project version \""
              + policy.projectVersion()
              + "\" does not start with a number, so until = "
              + spec.until().get()
              + " is not checked");
    }
    if (isExpired(spec, policy)) {
      diagnostics.report(
          RuleId.GB0502,
          element,
          "expired: until = "
              + spec.until().orElseThrow()
              + ", project version is "
              + policy.projectVersion());
      if (policy.closeExpired()) {
        return false;
      }
    }
    boolean noOp =
        !spec.visibility().isWiderThan(element.visibility())
            && !(element.kind().isType() && spec.selectsMembers())
            && !(element.kind().isType() && spec.unseal())
            && !element.has(ElementInfo.Flag.RECORD_ACCESSOR);
    if (noOp) {
      diagnostics.report(
          RuleId.GB0102,
          element,
          "already "
              + element.visibility().keyword()
              + "; @GlassBox(visibility = "
              + spec.visibility().keyword()
              + ") has no effect");
    }
    return openable;
  }

  /**
   * Checks the {@code @GlassBoxAudit} data of an element the policy requires it of (GB0108). The
   * audit is read from the source by the javac plugin: {@code @GlassBoxAudit} has source retention,
   * so no class file carries it.
   *
   * @param element the element annotated with {@code @GlassBox}
   * @param audit the element's own {@code @GlassBoxAudit}, {@code null} if it has none
   * @param diagnostics where findings are reported; its policy decides what is required
   */
  public static void checkAudit(
      ElementInfo element, @Nullable GlassBoxAuditSpec audit, Diagnostics diagnostics) {
    Policy policy = diagnostics.policy();
    List<String> missing = new ArrayList<>();
    List<String> suggestion = new ArrayList<>();
    if (policy.requiresAudit("risk") && (audit == null || !audit.rated())) {
      missing.add("risk");
      suggestion.add("risk = GlassBoxAudit.LOW");
    }
    if (policy.requiresAudit("ticket") && (audit == null || !audit.hasTicket())) {
      missing.add("ticket");
      suggestion.add("ticket = \"...\"");
    }
    if (!missing.isEmpty()) {
      diagnostics.report(
          RuleId.GB0108,
          element,
          "the project's GlassBox policy requires audit data: "
              + String.join(", ", missing)
              + "; add @GlassBoxAudit("
              + String.join(", ", suggestion)
              + ")");
    }
  }

  /**
   * Checks the project's deny list for types.
   *
   * @param element the type, or a member of the type
   * @param diagnostics where findings are reported
   * @return {@code true} if the type may be opened
   */
  public static boolean checkTargetAllowed(ElementInfo element, Diagnostics diagnostics) {
    Policy policy = diagnostics.policy();
    Optional<NamePattern> deniedTarget =
        firstMatch(policy.denyTargets(), Names.sourceName(element.ownerName()), element, policy);
    if (deniedTarget.isPresent()) {
      diagnostics.report(
          RuleId.GB0106,
          element,
          "type "
              + Names.sourceName(element.ownerName())
              + " is denied by the policy pattern \""
              + deniedTarget.get()
              + "\"");
      return false;
    }
    return true;
  }

  /**
   * Checks a member that a type-level declaration selects ({@code all}, {@code fields}, …) against
   * the policy's member rules.
   *
   * @param member the selected member
   * @param diagnostics where findings are reported
   * @return {@code true} if the member may be opened
   */
  public static boolean checkMemberAllowed(ElementInfo member, Diagnostics diagnostics) {
    Policy policy = diagnostics.policy();
    Optional<NamePattern> deniedName =
        firstMatch(policy.denyMemberNames(), member.name(), member, policy);
    if (deniedName.isPresent()) {
      diagnostics.report(
          RuleId.GB0107,
          member,
          "member name \""
              + member.name()
              + "\" is denied by the policy pattern \""
              + deniedName.get()
              + "\"");
      return false;
    }
    if (member.kind() == ElementKind.FIELD) {
      Optional<NamePattern> deniedType =
          firstMatch(policy.denyMemberTypes(), member.fieldType(), member, policy);
      if (deniedType.isPresent()) {
        diagnostics.report(
            RuleId.GB0107,
            member,
            "field type "
                + member.fieldType()
                + " is denied by the policy pattern \""
                + deniedType.get()
                + "\"");
        return false;
      }
    }
    return true;
  }

  /**
   * Tells whether a member may be selected by a type-level declaration at all. Synthetic members,
   * static initializers and enum constructors are never selected; members of interfaces and
   * annotation types are candidates like members of a class.
   *
   * @param member the candidate member
   * @return {@code true} if the member is a candidate
   */
  public static boolean isSelectable(ElementInfo member) {
    return unsupportedReason(member).isEmpty() && !"<clinit>".equals(member.name());
  }

  /**
   * Explains why an element can never be opened.
   *
   * @param element the element
   * @return the reason, or empty if the element is supported
   */
  public static Optional<String> unsupportedReason(ElementInfo element) {
    if (element.has(ElementInfo.Flag.SYNTHETIC)) {
      return Optional.of("synthetic elements are generated by the compiler and are never opened");
    }
    if (element.kind().isType() && element.has(ElementInfo.Flag.LOCAL_OR_ANONYMOUS)) {
      return Optional.of("local and anonymous classes cannot be opened");
    }
    if (element.kind() == ElementKind.CONSTRUCTOR && element.ownerKind() == ElementKind.ENUM) {
      return Optional.of("enum constructors cannot be opened; the JVM forbids creating enums");
    }
    return Optional.empty();
  }

  private static boolean isExpired(GlassBoxSpec spec, Policy policy) {
    if (spec.until().isEmpty() || policy.projectVersion().isBlank()) {
      return false;
    }
    return Version.parseProject(policy.projectVersion())
        .map(project -> project.compareTo(spec.until().get()) >= 0)
        .orElse(false);
  }

  private static Optional<NamePattern> firstMatch(
      PatternList patterns, String input, ElementInfo element, Policy policy) {
    if (patterns.isEmpty()) {
      return Optional.empty();
    }
    PlaceholderContext context = PlaceholderContext.of(element, policy.moduleName());
    for (NamePattern pattern : patterns.patterns()) {
      if (pattern.matches(input, context)) {
        return Optional.of(pattern);
      }
    }
    return Optional.empty();
  }
}
