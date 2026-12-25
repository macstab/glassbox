/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.core.internal;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import org.objectweb.asm.Opcodes;

import com.macstab.glassbox.rules.ConflictKind;
import com.macstab.glassbox.rules.Descriptors;
import com.macstab.glassbox.rules.Diagnostics;
import com.macstab.glassbox.rules.ElementInfo;
import com.macstab.glassbox.rules.ElementKind;
import com.macstab.glassbox.rules.Names;
import com.macstab.glassbox.rules.Overriding;
import com.macstab.glassbox.rules.RuleId;
import com.macstab.glassbox.rules.Visibility;

/**
 * Finds methods whose opening changes virtual dispatch ({@link RuleId#GB0301}) or would make a
 * subclass unloadable because it overrides an opened final method ({@link RuleId#GB0305}).
 *
 * <p>Since Java 11 javac compiles calls to private methods, also inside the declaring class, to
 * {@code invokevirtual}. Once such a method is opened, a subclass method with the same name and
 * descriptor overrides it and existing calls dispatch to the subclass. Checked cases:
 *
 * <ol>
 *   <li>a subclass declares the method, and the opened method was private, or package-private while
 *       the subclass lives in another package; existing virtual call sites must exist ({@link
 *       RuleId#GB0301}), unless the opened method is {@code final}: then the JVM refuses to load
 *       the subclass regardless of calls ({@link RuleId#GB0305}; {@code accept = OVERRIDE} cannot
 *       prevent that and so does not silence it),
 *   <li>a subclass inherits a {@code default} method with the same signature from an interface the
 *       opened class does not implement; the opened method then wins over the default method,
 *   <li>a private instance method of an interface: opened, it is a {@code default} method. A class
 *       implementing the interface that declares or inherits a method with the same signature then
 *       overrides it, and a second interface of that class with a {@code default} method of the
 *       same signature makes the two conflict.
 * </ol>
 */
public final class DispatchAnalyzer {

  private final ClassIndex index;
  private final Plan plan;
  private final Diagnostics diagnostics;
  private final ElementFactory elements;

  /**
   * Creates an analyzer.
   *
   * @param index all classes of the output
   * @param plan the planned changes
   * @param diagnostics where conflicts are reported
   */
  public DispatchAnalyzer(ClassIndex index, Plan plan, Diagnostics diagnostics) {
    this.index = index;
    this.plan = plan;
    this.diagnostics = diagnostics;
    this.elements = new ElementFactory(index);
  }

  /** Analyzes all planned method changes. */
  public void analyze() {
    for (Map.Entry<Plan.MemberKey, Plan.Change> entry : plan.methods().entrySet()) {
      Plan.Change change = entry.getValue();
      ElementInfo method = change.element();
      boolean overridable =
          method.kind() == ElementKind.METHOD
              && !method.has(ElementInfo.Flag.STATIC)
              && (method.visibility() == Visibility.PRIVATE
                  || method.visibility() == Visibility.PACKAGE);
      // accept = OVERRIDE silences a genuine dispatch change (GB0301), but an opened final method
      // stays unloadable either way (GB0305), so accepting it must not silence that.
      boolean candidate =
          overridable
              && (method.has(ElementInfo.Flag.FINAL)
                  || !change.spec().accepts(ConflictKind.OVERRIDE));
      if (candidate) {
        index
            .local(entry.getKey().owner())
            .ifPresent(owner -> {
              if (owner.isInterface()) {
                analyzeInterface(owner, entry.getKey(), change);
              } else {
                analyze(owner, entry.getKey(), change);
              }
            });
      }
    }
  }

  private void analyze(ClassInfo owner, Plan.MemberKey key, Plan.Change change) {
    Set<String> reported = new LinkedHashSet<>();
    for (ClassInfo subclass : index.subclassesOf(owner.name())) {
      Optional<ClassInfo.MethodInfo> declared = subclass.method(key.name(), key.descriptor());
      if (declared.isPresent()) {
        if (!declared.get().isInstanceMethod()
            || !overridesOnlyAfterOpening(owner, subclass, declared.get(), change)) {
          continue;
        }
        if (change.element().has(ElementInfo.Flag.FINAL)) {
          reportFinalOverride(change, key, subclass, at(subclass, declared.get()));
        } else if (hasVirtualCallSites(owner, key)) {
          report(
              change,
              Names.sourceName(Names.binaryName(subclass.name()))
                  + " declares the same method"
                  + at(subclass, declared.get())
                  + " and overrides it once it is opened; existing calls in the main code use"
                  + " invokevirtual and would dispatch to the subclass in tests");
        }
      } else if (!declaredBetween(subclass, owner, key)) {
        for (ClassInfo iface : introducedInterfaces(subclass)) {
          if (hasDefaultMethod(iface, key) && reported.add(iface.name())) {
            report(
                change,
                Names.sourceName(Names.binaryName(subclass.name()))
                    + " inherits the default method "
                    + Names.sourceName(Names.binaryName(iface.name()))
                    + "."
                    + key.name()
                    + "("
                    + Descriptors.toJavaParameters(key.descriptor())
                    + "); once opened, this method wins over the default method in tests");
          }
        }
      }
    }
  }

  private void analyzeInterface(ClassInfo owner, Plan.MemberKey key, Plan.Change change) {
    for (ClassInfo implementer : index.classes()) {
      if (implementer.name().equals(owner.name())
          || index.allInterfaces(implementer.name()).stream()
              .noneMatch(i -> i.name().equals(owner.name()))) {
        continue;
      }
      String name = Names.sourceName(Names.binaryName(implementer.name()));
      Optional<String> declaring = declaringInHierarchy(implementer, key);
      if (declaring.isPresent()) {
        String at =
            index
                .resolve(declaring.get())
                .flatMap(type -> type.method(key.name(), key.descriptor()).map(m -> at(type, m)))
                .orElse("");
        report(
            change,
            name
                + (declaring.get().equals(implementer.name())
                    ? " declares"
                    : " inherits from " + Names.sourceName(Names.binaryName(declaring.get())))
                + " a method with the same signature"
                + at
                + ", which overrides it once it is opened as a default method");
        continue;
      }
      for (ClassInfo other : index.allInterfaces(implementer.name())) {
        if (!other.name().equals(owner.name())
            && !extendsInterface(other, owner)
            && !extendsInterface(owner, other)
            && hasDefaultMethod(other, key)) {
          report(
              change,
              name
                  + " also inherits the default method "
                  + Names.sourceName(Names.binaryName(other.name()))
                  + "."
                  + key.name()
                  + "("
                  + Descriptors.toJavaParameters(key.descriptor())
                  + "); opened, the two default methods conflict");
          break;
        }
      }
    }
  }

  /** The class in the superclass chain (the class included) that declares an instance method. */
  private Optional<String> declaringInHierarchy(ClassInfo type, Plan.MemberKey key) {
    String current = type.name();
    Set<String> seen = new LinkedHashSet<>();
    while (current != null && seen.add(current)) {
      Optional<ClassInfo> info = index.resolve(current);
      if (info.isEmpty()) {
        return Optional.empty();
      }
      Optional<ClassInfo.MethodInfo> method = info.get().method(key.name(), key.descriptor());
      if (method.isPresent()
          && method.get().isInstanceMethod()
          && (method.get().access() & Opcodes.ACC_PRIVATE) == 0) {
        return Optional.of(current);
      }
      current = info.get().superName();
    }
    return Optional.empty();
  }

  private boolean extendsInterface(ClassInfo sub, ClassInfo sup) {
    return index.allInterfaces(sub.name()).stream().anyMatch(i -> i.name().equals(sup.name()));
  }

  private boolean overridesOnlyAfterOpening(
      ClassInfo owner, ClassInfo subclass, ClassInfo.MethodInfo method, Plan.Change change) {
    if (visibilityAfterOpening(subclass, method) == Visibility.PRIVATE) {
      return false;
    }
    boolean samePackage = owner.packageName().equals(subclass.packageName());
    return Overriding.createdByOpening(change.element().visibility(), change.target(), samePackage)
        && !overridesThroughOwnersPackage(owner, subclass, method, change);
  }

  /**
   * Tells whether a package-private method is already overridden before the opening through a class
   * between owner and subclass (JVMS §5.4.5): a public or protected method of such a class in the
   * owner's package overrides it, and the subclass method overrides that one in turn.
   */
  private boolean overridesThroughOwnersPackage(
      ClassInfo owner, ClassInfo subclass, ClassInfo.MethodInfo method, Plan.Change change) {
    if (change.element().visibility() != Visibility.PACKAGE) {
      return false;
    }
    for (ClassInfo between = superclassOf(subclass);
        !between.name().equals(owner.name());
        between = superclassOf(between)) {
      Optional<ClassInfo.MethodInfo> declared = between.method(method.name(), method.descriptor());
      if (declared.isPresent()
          && between.packageName().equals(owner.packageName())
          && Visibility.ofAccess(declared.get().access()).compareTo(Visibility.PROTECTED) >= 0) {
        return true;
      }
    }
    return false;
  }

  /** The superclass of a class between an owner and its subclass; it is in the output. */
  private ClassInfo superclassOf(ClassInfo type) {
    return index.resolve(type.superName()).orElseThrow();
  }

  private Visibility visibilityAfterOpening(ClassInfo owner, ClassInfo.MethodInfo method) {
    return plan.method(new Plan.MemberKey(owner.name(), method.name(), method.descriptor()))
        .map(Plan.Change::target)
        .orElse(Visibility.ofAccess(method.access()));
  }

  private boolean hasVirtualCallSites(ClassInfo owner, Plan.MemberKey key) {
    String root = dispatchRoot(owner, key);
    for (ClassInfo info : index.classes()) {
      for (ClassInfo.CallSite site : info.callSites()) {
        if (site.name().equals(key.name())
            && site.descriptor().equals(key.descriptor())
            && (index.isSameOrSubclass(site.owner(), owner.name())
                || index.isSameOrSubclass(owner.name(), site.owner())
                    && index.isSameOrSubclass(site.owner(), root))) {
          return true;
        }
      }
    }
    return false;
  }

  /**
   * The highest superclass whose method the opened method overrides once opened, directly or
   * transitively (JVMS §5.4.5); the owner itself if it overrides none. A call through this class or
   * any class between it and the owner can select the opened method, and so an override of it.
   */
  private String dispatchRoot(ClassInfo owner, Plan.MemberKey key) {
    String root = owner.name();
    Set<String> overridingPackages = new LinkedHashSet<>(Set.of(owner.packageName()));
    String current = owner.superName();
    while (current != null) {
      Optional<ClassInfo> info = index.resolve(current);
      if (info.isEmpty()) {
        break;
      }
      Optional<ClassInfo.MethodInfo> method = info.get().method(key.name(), key.descriptor());
      if (method.isPresent() && method.get().isInstanceMethod()) {
        Visibility visibility = visibilityAfterOpening(info.get(), method.get());
        if (visibility != Visibility.PRIVATE
            && (visibility != Visibility.PACKAGE
                || overridingPackages.contains(info.get().packageName()))) {
          root = current;
          overridingPackages.add(info.get().packageName());
        }
      }
      current = info.get().superName();
    }
    return root;
  }

  private boolean declaredBetween(ClassInfo subclass, ClassInfo owner, Plan.MemberKey key) {
    String current = subclass.superName();
    while (current != null && !current.equals(owner.name())) {
      Optional<ClassInfo> info = index.resolve(current);
      if (info.isEmpty()) {
        return false;
      }
      // A private or static method does not participate in virtual dispatch and so cannot shadow
      // the default method that the opened method would otherwise lose to.
      Optional<ClassInfo.MethodInfo> method = info.get().method(key.name(), key.descriptor());
      if (method.isPresent()
          && method.get().isInstanceMethod()
          && (method.get().access() & Opcodes.ACC_PRIVATE) == 0) {
        return true;
      }
      current = info.get().superName();
    }
    return false;
  }

  private List<ClassInfo> introducedInterfaces(ClassInfo subclass) {
    Set<String> inherited = new LinkedHashSet<>();
    if (subclass.superName() != null) {
      index.allInterfaces(subclass.superName()).forEach(info -> inherited.add(info.name()));
    }
    return index.allInterfaces(subclass.name()).stream()
        .filter(info -> !inherited.contains(info.name()))
        .toList();
  }

  private static boolean hasDefaultMethod(ClassInfo iface, Plan.MemberKey key) {
    return iface
        .method(key.name(), key.descriptor())
        .filter(m ->
            (m.access() & (Opcodes.ACC_ABSTRACT | Opcodes.ACC_STATIC | Opcodes.ACC_PRIVATE)) == 0)
        .isPresent();
  }

  /** Where a conflicting method is, as {@code " (path:line)"}; empty if its source is unknown. */
  private String at(ClassInfo owner, ClassInfo.MethodInfo method) {
    return diagnostics
        .locate(elements.method(owner, method))
        .map(location -> " (" + location + ")")
        .orElse("");
  }

  private void report(Plan.Change change, String detail) {
    // A final method stays a candidate even when accept = OVERRIDE (GB0305 cannot be silenced),
    // but GB0301 itself still is: it must not fire just because the method happens to be final.
    if (change.spec().accepts(ConflictKind.OVERRIDE)) {
      return;
    }
    diagnostics.report(
        RuleId.GB0301,
        change.element(),
        "opening this method changes virtual dispatch: "
            + detail
            + ". Narrow the selection or add accept = GlassBox.OVERRIDE with a reason");
  }

  /**
   * Reports a subclass that would override an opened final method. There is no {@code accept}
   * escape: the JVM refuses to load the subclass regardless, so the only way out is to change the
   * selection or the subclass.
   */
  private void reportFinalOverride(
      Plan.Change change, Plan.MemberKey key, ClassInfo subclass, String subclassLocation) {
    String subclassName = Names.sourceName(Names.binaryName(subclass.name()));
    diagnostics.report(
        RuleId.GB0305,
        change.element(),
        subclassName
            + " declares "
            + key.name()
            + "("
            + Descriptors.toJavaParameters(key.descriptor())
            + ")"
            + subclassLocation
            + ", which would override the opened final method; the JVM refuses to load "
            + subclassName
            + " in tests. Narrow the selection, or rename or make the subclass method private or"
            + " static.");
  }
}
