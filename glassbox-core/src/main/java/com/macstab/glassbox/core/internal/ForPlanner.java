/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.core.internal;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import java.util.regex.Pattern;

import org.jspecify.annotations.Nullable;

import com.macstab.glassbox.rules.AccessKind;
import com.macstab.glassbox.rules.ConflictKind;
import com.macstab.glassbox.rules.Declaration;
import com.macstab.glassbox.rules.DeclarationValidator;
import com.macstab.glassbox.rules.Descriptors;
import com.macstab.glassbox.rules.Diagnostics;
import com.macstab.glassbox.rules.ElementInfo;
import com.macstab.glassbox.rules.ElementKind;
import com.macstab.glassbox.rules.GlassBoxForSpec;
import com.macstab.glassbox.rules.GlassBoxSpec;
import com.macstab.glassbox.rules.Names;
import com.macstab.glassbox.rules.OpenedElement;
import com.macstab.glassbox.rules.RuleId;
import com.macstab.glassbox.rules.Severity;
import com.macstab.glassbox.rules.SourceLocation;
import com.macstab.glassbox.rules.TestCodeMessages;
import com.macstab.glassbox.rules.Visibility;

/**
 * Turns the {@code @GlassBoxFor} declarations for the classes of one library into a {@link Plan}.
 *
 * <p>Several test classes may declare the same type: the opened class is shared, so the plan holds
 * the union of all declarations. Each element remembers which test classes declared it; the javac
 * plugin lets only those use it.
 *
 * <ul>
 *   <li>The type itself and its enclosing types are opened, so tests can name them.
 *   <li>Without {@code methods}, {@code fields}, {@code constructors} and {@code types}, all
 *       declared members are opened; otherwise only the selected ones.
 *   <li>With {@code inherited}, members of superclasses in the same library are opened as well,
 *       together with the superclasses themselves.
 * </ul>
 */
public final class ForPlanner {

  /**
   * One declaration with its parsed attributes.
   *
   * @param declaration the declaration from the source scan
   * @param spec its parsed attributes
   * @param location where the declaration is; the findings about it are reported there
   */
  public record Request(Declaration declaration, GlassBoxForSpec spec, SourceLocation location) {}

  private final ClassIndex index;
  private final Set<String> library;
  private final ElementFactory elements;
  private final Diagnostics diagnostics;
  private final Map<Object, Merged> merged = new LinkedHashMap<>();

  /**
   * Creates a planner.
   *
   * @param index the classes of the library and of the project, for the analyses
   * @param library internal names of the classes of the library; only they are opened
   * @param diagnostics where findings are reported
   */
  public ForPlanner(ClassIndex index, Set<String> library, Diagnostics diagnostics) {
    this.index = index;
    this.library = Set.copyOf(library);
    this.elements = new ElementFactory(index);
    this.diagnostics = diagnostics;
  }

  /**
   * Plans all requests.
   *
   * @param requests the declarations for types of this library
   * @return the plan with the union of all declarations
   */
  public Plan plan(List<Request> requests) {
    for (Request request : requests) {
      plan(request);
    }
    Plan plan = new Plan();
    for (Merged change : merged.values()) {
      Plan.Change result = change.toChange();
      if (change.key instanceof String type) {
        plan.type(type, result);
      } else if (change.element.kind() == ElementKind.FIELD) {
        plan.field((Plan.MemberKey) change.key, result);
      } else {
        plan.method((Plan.MemberKey) change.key, result);
      }
    }
    return plan;
  }

  private void plan(Request request) {
    Declaration declaration = request.declaration();
    GlassBoxForSpec spec = request.spec();
    Diagnostics atDeclaration = diagnostics.at(request.location());
    String where = where(declaration);
    String declaredIn = Names.sourceName(declaration.testClass());
    String internalName = declaration.type().replace('.', '/');
    ClassInfo target = index.local(internalName).orElse(null);
    if (target == null) {
      // The library skipped the class (GB0303 says why), so there is nothing to open. With GB0303
      // switched off nothing said so: the declaration must not vanish silently.
      if (diagnostics.policy().severityOf(RuleId.GB0303) == Severity.NONE) {
        atDeclaration.reportAtLeast(
            RuleId.GB0303,
            Severity.WARN,
            declaredIn,
            "the declaration was skipped and opens nothing: the class could not be read" + where);
      }
      return;
    }
    ElementInfo type = elements.type(target);
    Optional<String> unsupported = typeProblem(type);
    if (unsupported.isPresent()) {
      atDeclaration.report(RuleId.GB0204, declaredIn, unsupported.get() + where);
      return;
    }
    if (!DeclarationValidator.checkTargetAllowed(type, atDeclaration)) {
      return;
    }
    OpenedElement.Grant grant =
        new OpenedElement.Grant(declaration.testClass(), spec.allow(), spec.deny());
    String origin = "@GlassBoxFor in " + Names.sourceName(declaration.testClass());
    for (ClassInfo enclosing = target; enclosing != null; enclosing = enclosingClass(enclosing)) {
      ElementInfo element = elements.type(enclosing);
      if (DeclarationValidator.checkTargetAllowed(element, atDeclaration)) {
        open(enclosing.name(), element, spec, grant, origin);
      }
    }
    List<ClassInfo> owners = new ArrayList<>();
    owners.add(target);
    if (spec.inherited()) {
      for (ClassInfo superclass : superclassesInLibrary(target)) {
        ElementInfo superType = elements.type(superclass);
        if (!DeclarationValidator.checkTargetAllowed(superType, atDeclaration)) {
          continue;
        }
        owners.add(superclass);
        // javac rejects members of an inaccessible class, even through an accessible subclass.
        open(superclass.name(), superType, spec, grant, origin);
      }
    }
    boolean all = spec.selectsAll();
    if (all || !spec.fields().isEmpty()) {
      select(
          spec.fields(),
          all,
          "fields",
          true,
          owners,
          target,
          spec,
          owner -> owner.fields().stream().map(f -> fieldCandidate(owner, f)).toList(),
          grant,
          origin,
          where,
          declaredIn,
          atDeclaration);
    }
    if (all || !spec.methods().isEmpty()) {
      select(
          spec.methods(),
          all,
          "methods",
          true,
          owners,
          target,
          spec,
          owner ->
              owner.methods().stream()
                  .filter(m -> !m.name().startsWith("<"))
                  .map(m -> methodCandidate(owner, m, m.name()))
                  .toList(),
          grant,
          origin,
          where,
          declaredIn,
          atDeclaration);
    }
    if (all || !spec.constructors().isEmpty()) {
      // Constructors are not inherited.
      select(
          spec.constructors(),
          all,
          "constructors",
          false,
          List.of(target),
          target,
          spec,
          owner ->
              owner.methods().stream()
                  .filter(m -> m.name().equals("<init>"))
                  .map(m -> methodCandidate(owner, m, sourceParameters(owner, m)))
                  .toList(),
          grant,
          origin,
          where,
          declaredIn,
          atDeclaration);
    }
    if (all || !spec.types().isEmpty()) {
      select(
          spec.types(),
          all,
          "types",
          false,
          List.of(target),
          target,
          spec,
          this::nestedCandidates,
          grant,
          origin,
          where,
          declaredIn,
          atDeclaration);
    }
  }

  /**
   * The parameter list a constructor pattern is matched against: the source parameters, erased and
   * fully qualified, comma and space separated, a varargs parameter as an array. The enclosing
   * instance javac puts first into the descriptor of an inner member class's constructor is not one
   * of them, so the pattern is the one the IDEs and {@code GlassBoxForSource} write.
   */
  private static String sourceParameters(ClassInfo owner, ClassInfo.MethodInfo constructor) {
    List<String> types = Descriptors.parameterTypes(constructor.descriptor());
    long synthetic = owner.isInnerMember() ? 1 : 0;
    return "(" + String.join(", ", types.stream().skip(synthetic).toList()) + ")";
  }

  /** A member that may be selected, with the name its pattern is matched against. */
  private record Candidate(Object key, ElementInfo element, String matchName) {}

  private void select(
      List<Pattern> patterns,
      boolean all,
      String attribute,
      boolean inheritable,
      List<ClassInfo> owners,
      ClassInfo target,
      GlassBoxForSpec spec,
      Function<ClassInfo, List<Candidate>> candidates,
      OpenedElement.Grant grant,
      String origin,
      String where,
      String declaredIn,
      Diagnostics atDeclaration) {
    List<Candidate> available = new ArrayList<>();
    for (ClassInfo owner : owners) {
      for (Candidate candidate : candidates.apply(owner)) {
        if (DeclarationValidator.isSelectable(candidate.element())) {
          available.add(candidate);
        }
      }
    }
    for (Candidate candidate : available) {
      boolean matches =
          all
              || patterns.stream()
                  .anyMatch(pattern -> pattern.matcher(candidate.matchName()).matches());
      if (matches && DeclarationValidator.checkMemberAllowed(candidate.element(), atDeclaration)) {
        open(candidate.key(), candidate.element(), spec, grant, origin);
      }
    }
    ElementInfo type = elements.type(target);
    for (Pattern pattern : patterns) {
      boolean matched = available.stream().anyMatch(c -> pattern.matcher(c.matchName()).matches());
      if (matched || GlassBoxForSpec.isInvalid(pattern)) {
        continue;
      }
      String targetName = type.ownerSimpleName();
      ClassInfo inheritedFrom =
          spec.inherited() || !inheritable ? null : matchingSuperclass(target, candidates, pattern);
      if (inheritedFrom != null) {
        atDeclaration.report(
            RuleId.GB0207,
            declaredIn,
            TestCodeMessages.patternMatchesInheritedOnly(
                    attribute,
                    pattern.pattern(),
                    targetName,
                    elements.type(inheritedFrom).ownerSimpleName())
                + where);
      } else {
        atDeclaration.report(
            RuleId.GB0203,
            declaredIn,
            TestCodeMessages.patternMatchesNothing(attribute, pattern.pattern(), targetName)
                + where);
      }
    }
  }

  private @Nullable ClassInfo matchingSuperclass(
      ClassInfo target, Function<ClassInfo, List<Candidate>> candidates, Pattern pattern) {
    for (ClassInfo superclass : superclassesInLibrary(target)) {
      for (Candidate candidate : candidates.apply(superclass)) {
        if (DeclarationValidator.isSelectable(candidate.element())
            && pattern.matcher(candidate.matchName()).matches()) {
          return superclass;
        }
      }
    }
    return null;
  }

  private Candidate fieldCandidate(ClassInfo owner, ClassInfo.FieldInfo field) {
    return new Candidate(
        new Plan.MemberKey(owner.name(), field.name(), field.descriptor()),
        elements.field(owner, field),
        field.name());
  }

  private Candidate methodCandidate(ClassInfo owner, ClassInfo.MethodInfo method, String match) {
    return new Candidate(
        new Plan.MemberKey(owner.name(), method.name(), method.descriptor()),
        elements.method(owner, method),
        match);
  }

  private List<Candidate> nestedCandidates(ClassInfo owner) {
    List<Candidate> result = new ArrayList<>();
    for (ClassInfo.InnerClassEntry entry : owner.innerClasses()) {
      if (owner.name().equals(entry.outerName()) && entry.innerName() != null) {
        index
            .local(entry.name())
            .filter(nested -> library.contains(nested.name()))
            .ifPresent(nested ->
                result.add(new Candidate(nested.name(), elements.type(nested), entry.innerName())));
      }
    }
    return result;
  }

  private void open(
      Object key,
      ElementInfo element,
      GlassBoxForSpec spec,
      OpenedElement.Grant grant,
      String origin) {
    if (!spec.visibility().isWiderThan(element.visibility())) {
      return;
    }
    merged.computeIfAbsent(key, k -> new Merged(k, element, origin)).add(spec, grant);
  }

  private static Optional<String> typeProblem(ElementInfo type) {
    if (type.kind() == ElementKind.ANNOTATION_TYPE) {
      return Optional.of(TestCodeMessages.annotationType(type.displayName()));
    }
    if (type.has(ElementInfo.Flag.LOCAL_OR_ANONYMOUS)) {
      return Optional.of(TestCodeMessages.localOrAnonymous(type.displayName()));
    }
    return Optional.empty();
  }

  private @Nullable ClassInfo enclosingClass(ClassInfo info) {
    return info.ownEntry()
        .map(ClassInfo.InnerClassEntry::outerName)
        .flatMap(index::local)
        .filter(outer -> library.contains(outer.name()))
        .orElse(null);
  }

  private List<ClassInfo> superclassesInLibrary(ClassInfo target) {
    List<ClassInfo> result = new ArrayList<>();
    String current = target.superName();
    while (current != null && library.contains(current)) {
      ClassInfo superclass = index.local(current).orElseThrow();
      result.add(superclass);
      current = superclass.superName();
    }
    return result;
  }

  private static String where(Declaration declaration) {
    return " (@GlassBoxFor in "
        + Names.sourceName(declaration.testClass())
        + ", "
        + declaration.location()
        + ")";
  }

  /** The union of all declarations for one element. */
  private static final class Merged {
    private final Object key;
    private final ElementInfo element;
    private final String origin;
    private Visibility target = Visibility.PRIVATE;
    private @Nullable Set<ConflictKind> accept;
    private final List<String> reasons = new ArrayList<>();
    private final Map<String, OpenedElement.Grant> grants = new LinkedHashMap<>();

    Merged(Object key, ElementInfo element, String origin) {
      this.key = key;
      this.element = element;
      this.origin = origin;
    }

    void add(GlassBoxForSpec spec, OpenedElement.Grant grant) {
      target = target.max(spec.visibility());
      // A conflict is accepted only if every declaration accepts it.
      Set<ConflictKind> accepted = EnumSet.noneOf(ConflictKind.class);
      accepted.addAll(spec.accept());
      if (accept == null) {
        accept = accepted;
      } else {
        accept.retainAll(accepted);
      }
      if (!spec.reason().isBlank() && !reasons.contains(spec.reason())) {
        reasons.add(spec.reason());
      }
      grants.merge(grant.testClass(), grant, Merged::union);
    }

    Plan.Change toChange() {
      // Access kinds are checked per grant, so the shared spec carries only what the analyses read.
      GlassBoxSpec spec =
          GlassBoxSpec.forOpening(
              String.join("; ", reasons),
              target,
              Set.of(),
              Set.of(),
              accept == null ? Set.of() : accept);
      return new Plan.Change(element, target, spec, origin, List.copyOf(grants.values()));
    }

    /**
     * Two declarations in the same test class: a kind is allowed if either declaration allows it.
     */
    private static OpenedElement.Grant union(OpenedElement.Grant a, OpenedElement.Grant b) {
      Set<AccessKind> allow = EnumSet.noneOf(AccessKind.class);
      for (AccessKind kind : AccessKind.values()) {
        if (a.allows(kind) || b.allows(kind)) {
          allow.add(kind);
        }
      }
      // An empty allow list means every kind.
      return new OpenedElement.Grant(
          a.testClass(), allow.size() == AccessKind.values().length ? Set.of() : allow, Set.of());
    }
  }
}
