/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.intellij;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import org.jetbrains.annotations.Nullable;

import com.intellij.codeInsight.daemon.impl.analysis.JavaModuleGraphUtil;
import com.intellij.openapi.roots.ProjectFileIndex;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.psi.JavaPsiFacade;
import com.intellij.psi.PsiAnnotation;
import com.intellij.psi.PsiAnnotationMemberValue;
import com.intellij.psi.PsiArrayInitializerMemberValue;
import com.intellij.psi.PsiClass;
import com.intellij.psi.PsiClassObjectAccessExpression;
import com.intellij.psi.PsiClassType;
import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiElementFactory;
import com.intellij.psi.PsiExpression;
import com.intellij.psi.PsiField;
import com.intellij.psi.PsiFile;
import com.intellij.psi.PsiJavaModule;
import com.intellij.psi.PsiLiteralExpression;
import com.intellij.psi.PsiMember;
import com.intellij.psi.PsiMethod;
import com.intellij.psi.PsiModifierList;
import com.intellij.psi.PsiModifierListOwner;
import com.intellij.psi.PsiReferenceExpression;
import com.intellij.psi.PsiVariable;
import com.intellij.psi.codeStyle.JavaCodeStyleManager;
import com.intellij.psi.util.PsiTreeUtil;
import com.intellij.psi.util.PsiUtil;
import com.intellij.psi.util.TypeConversionUtil;
import com.macstab.glassbox.rules.ConflictKind;
import com.macstab.glassbox.rules.OpeningSuggestions;
import com.macstab.glassbox.rules.Policy;

/**
 * Opens an element for test code, the way a developer would write it: {@code @GlassBox} on an
 * element of the project's own main code, {@code @GlassBoxFor} in the test class for a class of a
 * library or another module. An existing declaration is extended, never duplicated.
 */
final class Openers {

  static final String GLASSBOX = "com.macstab.glassbox.GlassBox";
  static final String GLASSBOX_FOR = "com.macstab.glassbox.api.GlassBoxFor";
  private static final String CONFLICT = "com.macstab.glassbox.api.Conflict";

  /** What has to be opened, and how. */
  enum Way {
    /** {@code @GlassBox} on the element in the project's main sources. */
    GLASSBOX,
    /** {@code @GlassBoxFor} in the test class. */
    GLASSBOX_FOR,
    /** Nothing GlassBox can do, for example for a JDK class or an interface member. */
    NONE
  }

  private Openers() {}

  /** Tells how an element can be opened for the test code at {@code place}. */
  static Way way(PsiMember target, PsiElement place) {
    PsiClass owner = target instanceof PsiClass type ? type : target.getContainingClass();
    if (owner == null || owner.isInterface() || owner.isAnnotationType()) {
      return Way.NONE;
    }
    if (owner.getQualifiedName() == null || isJdkClass(owner)) {
      return Way.NONE;
    }
    if (target instanceof PsiMethod method && method.isConstructor() && owner.isEnum()) {
      return Way.NONE;
    }
    VirtualFile file = PsiUtil.getVirtualFile(target);
    PsiFile targetFile = target.getContainingFile();
    if (file == null || targetFile == null) {
      return Way.NONE;
    }
    if (!ProjectFileIndex.getInstance(place.getProject()).isInSourceContent(file)) {
      return Way.GLASSBOX_FOR;
    }
    if (GlassBoxErrorFilter.isTestCode(targetFile)) {
      return Way.NONE;
    }
    // @GlassBox opens a member only for the tests of its own module (or suites of its project).
    return GlassBoxModules.opensTo(place, target) ? Way.GLASSBOX : Way.GLASSBOX_FOR;
  }

  /**
   * Tells whether a class belongs to the JDK, as the build decides it: by its module ({@code
   * java.*} or {@code jdk.*}), not by its package, so a library class in a {@code javax} package is
   * no JDK class.
   */
  static boolean isJdkClass(PsiClass type) {
    PsiJavaModule module = JavaModuleGraphUtil.findDescriptorByElement(type);
    String name = module == null ? "" : module.getName();
    return name.startsWith("java.") || name.startsWith("jdk.");
  }

  /**
   * Puts {@code @GlassBox} on an element of the main code, unless it has one: an empty reason
   * placeholder always, an {@code until} placeholder where the policy requires one, and {@code
   * accept = FRAMEWORK} for a framework annotation ({@link OpeningSuggestions#glassBox}). If {@code
   * onlyThisTestClass}, it is restricted to the test class at {@code place} with {@code
   * testClasses}.
   *
   * @param target the element, as it is in the project, for the policy and the conflicts
   * @param writable where to write: {@code target} itself, or its copy in a modification command
   * @param place the test code that needs the access, or {@code null} for no restriction
   */
  static @Nullable PsiAnnotation openWithGlassBox(
      PsiMember target,
      PsiModifierListOwner writable,
      @Nullable PsiElement place,
      boolean onlyThisTestClass) {
    PsiModifierList modifiers = writable.getModifierList();
    if (modifiers == null || modifiers.hasAnnotation(GLASSBOX)) {
      return null;
    }
    Policy policy = OpenedMembers.policy(target);
    String testClass = place == null ? null : testClassName(place);
    String text =
        OpeningSuggestions.glassBox(
            GLASSBOX,
            onlyThisTestClass && testClass != null ? regex(testClass) : null,
            policy,
            conflicts(target, policy));
    PsiAnnotation created =
        JavaPsiFacade.getElementFactory(writable.getProject())
            .createAnnotationFromText(text, writable);
    PsiAnnotation added = (PsiAnnotation) modifiers.addBefore(created, modifiers.getFirstChild());
    JavaCodeStyleManager.getInstance(writable.getProject()).shortenClassReferences(added);
    return added;
  }

  /**
   * The conflicts to accept right away: only {@link ConflictKind#FRAMEWORK} (GB0302), when the
   * element or its class carries an annotation of the policy's framework packages, the one conflict
   * the PSI tells cheaply and for certain. An overriding subclass (GB0301) is left to the build and
   * to the author's deliberate {@code accept}: the IDE never adds it on its own.
   */
  static Set<ConflictKind> conflicts(PsiMember target, Policy policy) {
    return hasFrameworkConflict(target, policy)
        ? EnumSet.of(ConflictKind.FRAMEWORK)
        : EnumSet.noneOf(ConflictKind.class);
  }

  /** GB0302: the element, or the class of a member, carries a framework annotation. */
  private static boolean hasFrameworkConflict(PsiMember target, Policy policy) {
    PsiClass owner = target instanceof PsiClass ? null : target.getContainingClass();
    return hasFrameworkAnnotation(target, policy)
        || owner != null && hasFrameworkAnnotation(owner, policy);
  }

  /** An {@code accept} value of {@code @GlassBoxFor} that also accepts the framework conflict. */
  private static String withFramework(@Nullable String accept) {
    String framework = CONFLICT + ".FRAMEWORK";
    if (accept == null) {
      return framework;
    }
    if (accept.matches("(?s).*\\bFRAMEWORK\\b.*")) {
      return accept;
    }
    return accept.startsWith("{")
        ? accept.substring(0, accept.lastIndexOf('}')) + ", " + framework + "}"
        : "{" + accept + ", " + framework + "}";
  }

  private static boolean hasFrameworkAnnotation(PsiModifierListOwner element, Policy policy) {
    PsiModifierList modifiers = element.getModifierList();
    if (modifiers == null) {
      return false;
    }
    for (PsiAnnotation annotation : modifiers.getAnnotations()) {
      String name = annotation.getQualifiedName();
      // Not reached today: an unresolved annotation does not get here; kept so it is skipped
      // instead of throwing.
      if (name != null && policy.isFrameworkAnnotation(name)) {
        return true;
      }
    }
    return false;
  }

  /** The simple name of the top-level class of the code at {@code place}, the test class. */
  static @Nullable String testClassName(PsiElement place) {
    PsiClass type = PsiTreeUtil.getParentOfType(place, PsiClass.class, false);
    PsiClass top = type;
    for (PsiClass outer = type;
        outer != null;
        outer = PsiTreeUtil.getParentOfType(outer, PsiClass.class, true)) {
      if (outer.getName() != null && !PsiUtil.isLocalClass(outer)) {
        top = outer;
      }
    }
    return top == null ? null : top.getName();
  }

  /**
   * Whether {@link #openWithGlassBoxFor} would change something: not for a place outside a test
   * class (an import) and not for a declaration without selection, which opens every member
   * already.
   */
  static boolean canOpenWithGlassBoxFor(PsiMember target, PsiElement place) {
    Declaration site = declarationSite(target, place);
    return site != null && !site.opensEveryMember(target);
  }

  /** Where {@code @GlassBoxFor} goes: the type it opens, its holder and the declaration there. */
  private record Declaration(
      PsiClass owner,
      @Nullable PsiVariable through,
      PsiModifierListOwner declaring,
      @Nullable PsiAnnotation existing) {

    boolean opensEveryMember(PsiMember target) {
      if (existing == null || attributeFor(target) == null) {
        return false;
      }
      Map<String, List<String>> lists = new LinkedHashMap<>();
      read(existing, lists, new LinkedHashMap<>());
      return lists.isEmpty();
    }
  }

  private static @Nullable Declaration declarationSite(PsiMember target, PsiElement place) {
    PsiClass owner =
        target instanceof PsiClass type ? ownerForType(type) : target.getContainingClass();
    PsiClass testClass = PsiTreeUtil.getParentOfType(place, PsiClass.class, false);
    while (testClass != null && (testClass.getName() == null || PsiUtil.isLocalClass(testClass))) {
      testClass = PsiTreeUtil.getParentOfType(testClass, PsiClass.class, true);
    }
    if (owner == null || testClass == null) {
      return null;
    }
    PsiVariable through = qualifierVariable(place, owner, testClass);
    PsiModifierListOwner declaring = through != null ? through : testClass;
    return new Declaration(
        owner, through, declaring, declarationFor(declaring, owner, through == null));
  }

  /**
   * Declares {@code @GlassBoxFor} for a member or class of a library, used at {@code place} in test
   * code. The declaration goes on the field the member is reached through, if it belongs to the
   * test class; otherwise on the test class, with {@code type = X.class}.
   */
  static @Nullable PsiAnnotation openWithGlassBoxFor(PsiMember target, PsiElement place) {
    Declaration site = declarationSite(target, place);
    if (site == null || site.opensEveryMember(target)) {
      return null;
    }
    PsiClass owner = site.owner();
    String attribute = attributeFor(target);
    String pattern = attribute == null ? null : patternFor(target);
    PsiVariable through = site.through();
    PsiModifierListOwner declaring = site.declaring();
    PsiAnnotation existing = site.existing();
    Map<String, List<String>> lists = new LinkedHashMap<>();
    Map<String, String> others = new LinkedHashMap<>();
    // A new declaration always gets an empty reason to fill; an existing one gets it only where the
    // policy or an accepted framework conflict requires it.
    Policy policy = OpenedMembers.policy(place);
    boolean framework = hasFrameworkConflict(target, policy);
    // The false case is not reached today: the rules always require the reason of @GlassBoxFor; it
    // is kept for a future policy that does not require it.
    boolean reasonRequired =
        OpeningSuggestions.requiredAttributesForGlassBoxFor().contains("value");
    if (existing != null) {
      read(existing, lists, others);
      if (reasonRequired) {
        others.putIfAbsent("reason", "\"\"");
      }
    } else {
      if (through == null) {
        others.put("type", owner.getQualifiedName() + ".class");
      }
      others.put("reason", "\"\"");
    }
    if (framework) {
      others.put("accept", withFramework(others.get("accept")));
    }
    if (pattern != null && !lists.getOrDefault(attribute, List.of()).contains(pattern)) {
      lists.computeIfAbsent(attribute, k -> new ArrayList<>()).add(pattern);
    }
    if (target instanceof PsiClass nested && nested != owner && nested.getName() != null) {
      String types = regex(nested.getName());
      if (!lists.getOrDefault("types", List.of()).contains(types)) {
        lists.computeIfAbsent("types", k -> new ArrayList<>()).add(types);
      }
    }
    String text = annotationText(lists, others);
    PsiElementFactory factory = JavaPsiFacade.getElementFactory(place.getProject());
    PsiAnnotation created = factory.createAnnotationFromText(text, declaring);
    PsiAnnotation result;
    if (existing != null) {
      result = (PsiAnnotation) existing.replace(created);
    } else {
      PsiModifierList modifiers = declaring.getModifierList();
      // Not reached today: a class and a field always have a modifier list; kept so a PSI change
      // makes the fix do nothing instead of throwing.
      if (modifiers == null) {
        return null;
      }
      result = (PsiAnnotation) modifiers.addBefore(created, modifiers.getFirstChild());
    }
    JavaCodeStyleManager.getInstance(place.getProject()).shortenClassReferences(result);
    return result;
  }

  /**
   * The type to declare for a nested type: its top-level class opens nested types with {@code
   * types}.
   */
  private static @Nullable PsiClass ownerForType(PsiClass type) {
    PsiClass outer = type.getContainingClass();
    return outer != null ? outer : type;
  }

  private static @Nullable String attributeFor(PsiMember target) {
    if (target instanceof PsiField) {
      return "fields";
    }
    if (target instanceof PsiMethod method) {
      return method.isConstructor() ? "constructors" : "methods";
    }
    return null;
  }

  /**
   * A pattern that matches exactly this member: its name, or the parameter list of a constructor.
   */
  static @Nullable String patternFor(PsiMember target) {
    if (target instanceof PsiMethod method && method.isConstructor()) {
      String parameters =
          java.util.Arrays.stream(method.getParameterList().getParameters())
              .map(p -> TypeConversionUtil.erasure(p.getType()).getCanonicalText())
              .collect(Collectors.joining(", "));
      return regex("(" + parameters + ")");
    }
    String name = target.getName();
    return name == null ? null : regex(name);
  }

  /** Escapes the characters of a name that are special in a regular expression. */
  static String regex(String text) {
    return OpeningSuggestions.regex(text);
  }

  /** The field or variable of the test class the access goes through, if its type is the owner. */
  private static @Nullable PsiVariable qualifierVariable(
      PsiElement place, PsiClass owner, PsiClass testClass) {
    PsiReferenceExpression reference =
        place instanceof PsiReferenceExpression ref
            ? ref
            : PsiTreeUtil.getParentOfType(place, PsiReferenceExpression.class, false);
    PsiExpression qualifier = reference == null ? null : reference.getQualifierExpression();
    if (qualifier instanceof PsiReferenceExpression qualifierReference
        && qualifierReference.resolve() instanceof PsiVariable variable
        && variable.getType() instanceof PsiClassType type
        && owner.equals(type.resolve())) {
      if (variable instanceof PsiField field && testClass.equals(field.getContainingClass())) {
        return field;
      }
      if (!(variable instanceof PsiField) && PsiTreeUtil.isAncestor(testClass, variable, true)) {
        return variable;
      }
    }
    return null;
  }

  /** An existing {@code @GlassBoxFor} on the declaring element for the owner. */
  private static @Nullable PsiAnnotation declarationFor(
      PsiModifierListOwner declaring, PsiClass owner, boolean onClass) {
    PsiModifierList modifiers = declaring.getModifierList();
    if (modifiers == null) {
      return null;
    }
    for (PsiAnnotation annotation : modifiers.getAnnotations()) {
      if (!GLASSBOX_FOR.equals(annotation.getQualifiedName())) {
        continue;
      }
      if (!onClass) {
        return annotation;
      }
      PsiAnnotationMemberValue type = annotation.findDeclaredAttributeValue("type");
      PsiAnnotationMemberValue typeName = annotation.findDeclaredAttributeValue("typeName");
      if (type instanceof PsiClassObjectAccessExpression literal
          && literal.getOperand().getType() instanceof PsiClassType classType
          && owner.equals(classType.resolve())) {
        return annotation;
      }
      if (typeName instanceof PsiLiteralExpression literal
          && literal.getValue() instanceof String binary
          && binary.replace('$', '.').equals(owner.getQualifiedName())) {
        return annotation;
      }
    }
    return null;
  }

  private static final Set<String> LIST_ATTRIBUTES =
      Set.of("methods", "fields", "constructors", "types");

  private static void read(
      PsiAnnotation annotation, Map<String, List<String>> lists, Map<String, String> others) {
    for (var attribute : annotation.getParameterList().getAttributes()) {
      String name = attribute.getAttributeName();
      PsiAnnotationMemberValue value = attribute.getValue();
      if (value == null) {
        continue;
      }
      if (LIST_ATTRIBUTES.contains(name)) {
        List<String> items = new ArrayList<>();
        if (value instanceof PsiArrayInitializerMemberValue array) {
          for (PsiAnnotationMemberValue item : array.getInitializers()) {
            if (item instanceof PsiLiteralExpression literal
                && literal.getValue() instanceof String text) {
              items.add(text);
            }
          }
        } else if (value instanceof PsiLiteralExpression literal
            && literal.getValue() instanceof String text) {
          items.add(text);
        }
        lists.put(name, items);
      } else {
        others.put(name, value.getText());
      }
    }
  }

  private static String annotationText(
      Map<String, List<String>> lists, Map<String, String> others) {
    List<String> attributes = new ArrayList<>();
    String type = others.remove("type");
    String typeName = others.remove("typeName");
    if (type != null) {
      attributes.add("type = " + type);
    }
    if (typeName != null) {
      attributes.add("typeName = " + typeName);
    }
    for (String name : List.of("methods", "fields", "constructors", "types")) {
      List<String> items = lists.get(name);
      if (items == null || items.isEmpty()) {
        continue;
      }
      Set<String> unique = new LinkedHashSet<>(items);
      String values = unique.stream().map(Openers::literal).collect(Collectors.joining(", "));
      attributes.add(name + " = " + (unique.size() == 1 ? values : "{" + values + "}"));
    }
    others.forEach((name, text) -> attributes.add(name + " = " + text));
    return "@"
        + GLASSBOX_FOR
        + (attributes.isEmpty() ? "" : "(" + String.join(", ", attributes) + ")");
  }

  private static String literal(String text) {
    return '"' + text.replace("\\", "\\\\").replace("\"", "\\\"") + '"';
  }
}
