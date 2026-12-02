/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.core.internal;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.TreeSet;

import com.macstab.glassbox.rules.ConflictKind;
import com.macstab.glassbox.rules.Descriptors;
import com.macstab.glassbox.rules.Diagnostics;
import com.macstab.glassbox.rules.Policy;
import com.macstab.glassbox.rules.RuleId;

/**
 * Finds opened elements that a framework treats differently once they are public ({@link
 * RuleId#GB0302}): proxies intercept public methods, serializers pick up public fields.
 */
public final class FrameworkAnalyzer {

  private final ClassIndex index;
  private final Plan plan;
  private final Diagnostics diagnostics;

  /**
   * Creates an analyzer.
   *
   * @param index all classes of the output
   * @param plan the planned changes
   * @param diagnostics where conflicts are reported
   */
  public FrameworkAnalyzer(ClassIndex index, Plan plan, Diagnostics diagnostics) {
    this.index = index;
    this.plan = plan;
    this.diagnostics = diagnostics;
  }

  /** Analyzes all planned changes. */
  public void analyze() {
    Policy policy = diagnostics.policy();
    for (ClassInfo info : index.classes()) {
      List<String> classAnnotations = frameworkAnnotations(info.annotations(), policy);
      check(plan.type(info.name()), classAnnotations, List.of());
      for (ClassInfo.FieldInfo field : info.fields()) {
        check(
            plan.field(new Plan.MemberKey(info.name(), field.name(), field.descriptor())),
            classAnnotations,
            frameworkAnnotations(field.annotations(), policy));
      }
      for (ClassInfo.MethodInfo method : info.methods()) {
        check(
            plan.method(new Plan.MemberKey(info.name(), method.name(), method.descriptor())),
            classAnnotations,
            frameworkAnnotations(method.annotations(), policy));
      }
    }
  }

  private void check(Optional<Plan.Change> change, List<String> onClass, List<String> onElement) {
    if (change.isEmpty()
        || change.get().spec().accepts(ConflictKind.FRAMEWORK)
        || (onClass.isEmpty() && onElement.isEmpty())) {
      return;
    }
    List<String> found = new ArrayList<>(new TreeSet<>(onElement));
    for (String annotation : new TreeSet<>(onClass)) {
      found.add(annotation + " (on the class)");
    }
    diagnostics.report(
        RuleId.GB0302,
        change.get().element(),
        "framework annotations "
            + found
            + " may treat the element differently once it is opened (proxies intercept public"
            + " methods, serializers pick up public fields). Add accept = GlassBox.FRAMEWORK with"
            + " a reason if this is intended");
  }

  private static List<String> frameworkAnnotations(List<String> descriptors, Policy policy) {
    List<String> result = new ArrayList<>();
    for (String descriptor : descriptors) {
      String type = Descriptors.toJavaType(descriptor);
      if (policy.isFrameworkAnnotation(type)) {
        result.add("@" + type);
      }
    }
    return result;
  }
}
