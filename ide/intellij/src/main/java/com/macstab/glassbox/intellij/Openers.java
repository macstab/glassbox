/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.intellij;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

import org.jetbrains.annotations.Nullable;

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
import com.intellij.psi.PsiLiteralExpression;
import com.intellij.psi.PsiMember;
import com.intellij.psi.PsiMethod;
import com.intellij.psi.PsiModifier;
import com.intellij.psi.PsiModifierList;
import com.intellij.psi.PsiModifierListOwner;
import com.intellij.psi.PsiReferenceExpression;
import com.intellij.psi.PsiVariable;
import com.intellij.psi.codeStyle.JavaCodeStyleManager;
import com.intellij.psi.search.GlobalSearchScope;
import com.intellij.psi.search.LocalSearchScope;
import com.intellij.psi.search.searches.ClassInheritorsSearch;
import com.intellij.psi.search.searches.ReferencesSearch;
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
    String name = owner.getQualifiedName();
    if (name == null
        || name.startsWith("java.")
        || name.startsWith("javax.")
        || name.startsWith("jdk.")) {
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
    return GlassBoxErrorFilter.isTestCode(targetFile) ? Way.NONE : Way.GLASSBOX;
  }

  /**
   * Puts {@code @GlassBox} on an element of the main code, unless it has one, with what the build
   * requires of it ({@link OpeningSuggestions#glassBox}): placeholders for the reason and the
   * expiry the policy requires, and {@code accept} for the conflicts the opening causes. For the
   * test code at {@code place}, a new declaration gets a first reason (which test needs the access)
   * where none is required and, if {@code onlyThisTestClass}, is restricted to that test class with
   * {@code testClasses}.
   *
   * @param target the element, as it is in the project, for the policy and the conflicts
   * @param writable where to write: {@code target} itself, or its copy in a modification command
   * @param place the test code that needs the access, or {@code null} for no suggested reason
   */
  static void openWithGlassBox(
      PsiMember target,
      PsiModifierListOwner writable,
      @Nullable PsiElement place,
      boolean onlyThisTestClass) {
    PsiModifierList modifiers = writable.getModifierList();
    if (modifiers == null || modifiers.hasAnnotation(GLASSBOX)) {
      return;
    }
    Policy policy = OpenedMembers.policy(target);
    String testClass = place == null ? null : testClassName(place);
    String text =
        OpeningSuggestions.glassBox(
            GLASSBOX,
            testClass == null ? null : OpeningSuggestions.usedDirectlyBy(testClass),
            onlyThisTestClass && testClass != null ? regex(testClass) : null,
            policy,
            conflicts(target, policy));
    PsiAnnotation created =
        JavaPsiFacade.getElementFactory(writable.getProject())
            .createAnnotationFromText(text, writable);
    PsiAnnotation added = (PsiAnnotation) modifiers.addBefore(created, modifiers.getFirstChild());
    JavaCodeStyleManager.getInstance(writable.getProject()).shortenClassReferences(added);
  }

  /**
   * The conflicts the build will report once an element is opened, as far as the PSI tells them
   * cheaply and for certain; a conflict not found here is still reported by the build.
   *
   * <ul>
   *   <li>{@link ConflictKind#FRAMEWORK} (GB0302): the element or its class carries an annotation
   *       of the policy's framework packages.
   *   <li>{@link ConflictKind#OVERRIDE} (GB0301): a method of a class, private or package-private,
   *       that a subclass of the project would override once opened, as the transformer and the
   *       javac plugin check it: the subclass is test code, the method is {@code final}, or the
   *       class calls it. Calls from other classes of the package and inherited default methods are
   *       left to the build.
   * </ul>
   */
  static Set<ConflictKind> conflicts(PsiMember target, Policy policy) {
    Set<ConflictKind> conflicts = EnumSet.noneOf(ConflictKind.class);
    if (hasFrameworkConflict(target, policy)) {
      conflicts.add(ConflictKind.FRAMEWORK);
    }
    PsiClass owner = target.getContainingClass();
    if (target instanceof PsiMethod method
        && owner != null
        && overriddenOnceOpened(method, owner)) {
      conflicts.add(ConflictKind.OVERRIDE);
    }
    return conflicts;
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
      if (name != null && policy.isFrameworkAnnotation(name)) {
        return true;
      }
    }
    return false;
  }

  private static boolean overriddenOnceOpened(PsiMethod method, PsiClass owner) {
    boolean packagePrivate = method.hasModifierProperty(PsiModifier.PACKAGE_LOCAL);
    if (method.isConstructor()
        || method.hasModifierProperty(PsiModifier.STATIC)
        || owner.isInterface()
        || !(packagePrivate || method.hasModifierProperty(PsiModifier.PRIVATE))) {
      return false;
    }
    String ownerPackage = PsiUtil.getPackageName(owner);
    // forEach stops at the first subclass that overrides, and then answers false.
    return !ClassInheritorsSearch.search(
            owner, GlobalSearchScope.projectScope(owner.getProject()), true)
        .forEach(subclass -> {
          PsiMethod declared = subclass.findMethodBySignature(method, false);
          if (declared == null
              || declared.hasModifierProperty(PsiModifier.STATIC)
              || declared.hasModifierProperty(PsiModifier.PRIVATE)
              || packagePrivate && Objects.equals(ownerPackage, PsiUtil.getPackageName(subclass))) {
            return true;
          }
          PsiFile file = subclass.getContainingFile();
          return !(file != null && GlassBoxErrorFilter.isTestCode(file)
              || method.hasModifierProperty(PsiModifier.FINAL)
              || calledInItsClass(method));
        });
  }

  /** Whether the top-level class of a method calls it or refers to it: virtual call sites. */
  private static boolean calledInItsClass(PsiMethod method) {
    PsiClass top = PsiUtil.getTopLevelClass(method);
    return top != null
        && ReferencesSearch.search(method, new LocalSearchScope(top)).findFirst() != null;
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
   * A suggested risk for opening a library member: {@code HIGH} for what looks like a secret (its
   * name, or a {@code char[]} field), otherwise none, leaving it {@code UNRATED}.
   */
  static @Nullable String riskFor(PsiMember target) {
    boolean secret =
        target.getName() != null && OpeningSuggestions.looksSecret(target.getName())
            || target instanceof PsiField field
                && "char[]".equals(field.getType().getCanonicalText());
    return secret ? "com.macstab.glassbox.api.Risk.HIGH" : null;
  }

  /**
   * Declares {@code @GlassBoxFor} for a member or class of a library, used at {@code place} in test
   * code. The declaration goes on the field the member is reached through, if it belongs to the
   * test class; otherwise on the test class, with {@code type = X.class}.
   */
  static void openWithGlassBoxFor(PsiMember target, PsiElement place) {
    openWithGlassBoxFor(target, place, false);
  }

  /**
   * As {@link #openWithGlassBoxFor(PsiMember, PsiElement)}; with {@code suggest}, a new declaration
   * also gets a first reason (which test needs the access) and, for what looks like a secret, the
   * risk {@code HIGH}.
   */
  static void openWithGlassBoxFor(PsiMember target, PsiElement place, boolean suggest) {
    PsiClass owner =
        target instanceof PsiClass type ? ownerForType(type) : target.getContainingClass();
    PsiClass testClass = PsiTreeUtil.getParentOfType(place, PsiClass.class, false);
    while (testClass != null && (testClass.getName() == null || PsiUtil.isLocalClass(testClass))) {
      testClass = PsiTreeUtil.getParentOfType(testClass, PsiClass.class, true);
    }
    if (owner == null || testClass == null) {
      return;
    }
    String attribute = attributeFor(target);
    String pattern = attribute == null ? null : patternFor(target);
    PsiVariable through = qualifierVariable(place, owner, testClass);
    PsiModifierListOwner declaring = through != null ? through : testClass;
    PsiAnnotation existing = declarationFor(declaring, owner, through == null);
    Map<String, List<String>> lists = new LinkedHashMap<>();
    Map<String, String> others = new LinkedHashMap<>();
    // What the build requires of the declaration: a reason by the policy or for an accepted
    // framework conflict, left empty for the author to fill.
    Policy policy = OpenedMembers.policy(place);
    boolean framework = hasFrameworkConflict(target, policy);
    boolean reasonRequired =
        OpeningSuggestions.requiredAttributes(policy, framework).contains("value");
    if (existing != null) {
      read(existing, lists, others);
      if (lists.isEmpty() && pattern != null) {
        // A declaration without selection opens every member already.
        return;
      }
      if (reasonRequired) {
        others.putIfAbsent("reason", "\"\"");
      }
    } else {
      if (through == null) {
        others.put("type", owner.getQualifiedName() + ".class");
      }
      String reasonTest = suggest ? testClassName(place) : null;
      if (reasonRequired) {
        others.put("reason", "\"\"");
      } else if (reasonTest != null) {
        others.put("reason", literal(OpeningSuggestions.usedDirectlyBy(reasonTest)));
      }
      String risk = suggest ? riskFor(target) : null;
      if (risk != null) {
        others.put("risk", risk);
      }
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
      if (modifiers == null) {
        return;
      }
      result = (PsiAnnotation) modifiers.addBefore(created, modifiers.getFirstChild());
    }
    JavaCodeStyleManager.getInstance(place.getProject()).shortenClassReferences(result);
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
