/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.core.internal;

import java.util.Map;
import java.util.Objects;

import com.macstab.glassbox.rules.DeclarationValidator;
import com.macstab.glassbox.rules.Diagnostics;
import com.macstab.glassbox.rules.ElementInfo;
import com.macstab.glassbox.rules.ElementKind;
import com.macstab.glassbox.rules.GlassBoxSpec;
import com.macstab.glassbox.rules.RuleId;

/**
 * Pass 1, second half: turns the {@code @GlassBox} declarations of all classes into a {@link Plan}.
 *
 * <p>A member's own {@code @GlassBox} takes precedence over a type-level selection such as {@code
 * all = true}.
 */
public final class Planner {

  private static final String ON_ELEMENT = "@GlassBox";

  private final ClassIndex index;
  private final ElementFactory elements;
  private final Diagnostics diagnostics;

  /**
   * Creates a planner.
   *
   * @param index all classes of the output
   * @param diagnostics where findings are reported
   */
  public Planner(ClassIndex index, Diagnostics diagnostics) {
    this.index = index;
    this.elements = new ElementFactory(index);
    this.diagnostics = diagnostics;
  }

  /**
   * Plans all changes.
   *
   * @return the plan
   */
  public Plan plan() {
    Plan plan = new Plan();
    for (ClassInfo info : index.classes()) {
      planType(info, plan);
      for (ClassInfo.FieldInfo field : info.fields()) {
        Map<String, Object> raw = field.glassBox();
        if (raw != null) {
          planMember(elements.field(info, field), raw, plan, key(info, field));
        }
      }
      for (ClassInfo.MethodInfo method : info.methods()) {
        Map<String, Object> raw = method.glassBox();
        // javac copies the annotation onto the bridge; the bridged method is planned on its own.
        // A record component's annotation is copied onto its implicit accessor too; it is planned
        // once, on the component's field.
        if (raw != null && !method.isBridge() && !copiedToAccessor(info, method)) {
          planMember(elements.method(info, method), raw, plan, key(info, method));
        }
      }
    }
    return plan;
  }

  /**
   * Whether the method is a record accessor carrying the very annotation of its component. An
   * explicit accessor with an annotation of its own differs from the component's and is planned.
   */
  private boolean copiedToAccessor(ClassInfo info, ClassInfo.MethodInfo method) {
    return elements.method(info, method).has(ElementInfo.Flag.RECORD_ACCESSOR)
        && info.fields().stream()
            .anyMatch(
                field ->
                    field.name().equals(method.name())
                        && Objects.equals(field.glassBox(), method.glassBox()));
  }

  private void planType(ClassInfo info, Plan plan) {
    Map<String, Object> raw = info.glassBox();
    if (raw == null) {
      return;
    }
    ElementInfo type = elements.type(info);
    GlassBoxSpec spec = GlassBoxSpec.parse(raw, type, diagnostics);
    if (!DeclarationValidator.validate(type, spec, diagnostics)) {
      return;
    }
    if (spec.visibility().isWiderThan(type.visibility())) {
      plan.type(info.name(), new Plan.Change(type, spec.visibility(), spec, ON_ELEMENT));
    }
    if (spec.unseal()) {
      if (info.isSealed()) {
        plan.unseal(info.name());
      } else {
        diagnostics.report(
            RuleId.GB0104, type, "unseal = true applies to sealed classes and interfaces only");
      }
    }
    if (spec.selectsMembers()) {
      selectMembers(info, type, spec, plan);
    }
  }

  private void planMember(
      ElementInfo element, Map<String, Object> raw, Plan plan, Plan.MemberKey key) {
    GlassBoxSpec spec = GlassBoxSpec.parse(raw, element, diagnostics);
    if (!DeclarationValidator.validate(element, spec, diagnostics)
        || !spec.visibility().isWiderThan(element.visibility())) {
      return;
    }
    Plan.Change change = new Plan.Change(element, spec.visibility(), spec, ON_ELEMENT);
    if (element.kind() == ElementKind.FIELD) {
      plan.field(key, change);
    } else {
      plan.method(key, change);
    }
  }

  private void selectMembers(ClassInfo info, ElementInfo type, GlassBoxSpec spec, Plan plan) {
    String origin = "@GlassBox on " + type.displayName();
    if (spec.selects(ElementKind.FIELD)) {
      for (ClassInfo.FieldInfo field : info.fields()) {
        if (field.glassBox() == null) {
          ElementInfo element = elements.field(info, field);
          if (isCandidate(element, spec)) {
            plan.field(key(info, field), new Plan.Change(element, spec.visibility(), spec, origin));
          }
        }
      }
    }
    for (ClassInfo.MethodInfo method : info.methods()) {
      ElementKind kind =
          "<init>".equals(method.name()) ? ElementKind.CONSTRUCTOR : ElementKind.METHOD;
      if (method.glassBox() == null && spec.selects(kind)) {
        ElementInfo element = elements.method(info, method);
        if (isCandidate(element, spec)) {
          plan.method(key(info, method), new Plan.Change(element, spec.visibility(), spec, origin));
        }
      }
    }
    if (spec.selects(ElementKind.CLASS)) {
      for (ClassInfo.InnerClassEntry entry : info.innerClasses()) {
        if (!info.name().equals(entry.outerName()) || entry.innerName() == null) {
          continue;
        }
        index
            .local(entry.name())
            .filter(nested -> nested.glassBox() == null)
            .ifPresent(nested -> {
              ElementInfo element = elements.type(nested);
              if (DeclarationValidator.unsupportedReason(element).isEmpty()
                  && spec.visibility().isWiderThan(element.visibility())
                  && DeclarationValidator.checkTargetAllowed(element, diagnostics)) {
                plan.type(nested.name(), new Plan.Change(element, spec.visibility(), spec, origin));
              }
            });
      }
    }
  }

  private boolean isCandidate(ElementInfo member, GlassBoxSpec spec) {
    return DeclarationValidator.isSelectable(member)
        && spec.visibility().isWiderThan(member.visibility())
        && DeclarationValidator.checkMemberAllowed(member, diagnostics);
  }

  private static Plan.MemberKey key(ClassInfo owner, ClassInfo.FieldInfo field) {
    return new Plan.MemberKey(owner.name(), field.name(), field.descriptor());
  }

  private static Plan.MemberKey key(ClassInfo owner, ClassInfo.MethodInfo method) {
    return new Plan.MemberKey(owner.name(), method.name(), method.descriptor());
  }
}
