/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.jdt.fixes;

import java.util.EnumSet;
import java.util.Set;

import org.eclipse.jdt.core.dom.IAnnotationBinding;
import org.eclipse.jdt.core.dom.IBinding;
import org.eclipse.jdt.core.dom.ITypeBinding;

import com.macstab.glassbox.rules.ConflictKind;
import com.macstab.glassbox.rules.Policy;

/**
 * The one conflict of an opening that the IDE can tell cheaply and for certain: a framework
 * annotation on the element or its class ({@code GB0302}), accepted right away. Every other
 * conflict, an overriding subclass ({@code GB0301}) included, is left to the build and to the
 * author's deliberate {@code accept}: the IDE never adds it on its own.
 */
final class Conflicts {

  private Conflicts() {}

  /**
   * The conflicts to accept when opening an element of the project's main code with
   * {@code @GlassBox}.
   *
   * @param target the element
   * @param policy the policy with the framework packages
   * @return {@link ConflictKind#FRAMEWORK} for a framework annotation, otherwise none
   */
  static Set<ConflictKind> ofGlassBox(IBinding target, Policy policy) {
    Set<ConflictKind> conflicts = EnumSet.noneOf(ConflictKind.class);
    if (framework(target, policy)) {
      conflicts.add(ConflictKind.FRAMEWORK);
    }
    return conflicts;
  }

  /**
   * Whether the element or its class carries an annotation of a framework ({@code GB0302}); for a
   * type, its own annotations.
   *
   * @param target the element
   * @param policy the policy with the framework packages
   * @return {@code true} for a framework conflict
   */
  static boolean framework(IBinding target, Policy policy) {
    if (frameworkAnnotated(target, policy)) {
      return true;
    }
    ITypeBinding owner = target instanceof ITypeBinding ? null : Openers.owner(target);
    return owner != null && frameworkAnnotated(owner, policy);
  }

  private static boolean frameworkAnnotated(IBinding binding, Policy policy) {
    for (IAnnotationBinding annotation : binding.getAnnotations()) {
      ITypeBinding type = annotation.getAnnotationType();
      // The null case is not reached today: JDT gives every annotation a type, even an unresolved
      // one; kept so an IDE change skips it instead of throwing.
      if (type != null && policy.isFrameworkAnnotation(type.getErasure().getBinaryName())) {
        return true;
      }
    }
    return false;
  }
}
