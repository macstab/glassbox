/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.intellij;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import org.jetbrains.annotations.Nullable;

import com.intellij.openapi.project.DumbService;
import com.intellij.openapi.project.IndexNotReadyException;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.openapi.vfs.VirtualFileManager;
import com.intellij.psi.JavaPsiFacade;
import com.intellij.psi.PsiAnnotation;
import com.intellij.psi.PsiAnnotationMemberValue;
import com.intellij.psi.PsiArrayInitializerMemberValue;
import com.intellij.psi.PsiClass;
import com.intellij.psi.PsiClassObjectAccessExpression;
import com.intellij.psi.PsiClassType;
import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiEllipsisType;
import com.intellij.psi.PsiEnumConstant;
import com.intellij.psi.PsiExpression;
import com.intellij.psi.PsiField;
import com.intellij.psi.PsiImportStatementBase;
import com.intellij.psi.PsiJavaFile;
import com.intellij.psi.PsiMember;
import com.intellij.psi.PsiMethod;
import com.intellij.psi.PsiMethodReferenceExpression;
import com.intellij.psi.PsiModifier;
import com.intellij.psi.PsiModifierListOwner;
import com.intellij.psi.PsiNewExpression;
import com.intellij.psi.PsiRecordComponent;
import com.intellij.psi.PsiReferenceExpression;
import com.intellij.psi.PsiReferenceList;
import com.intellij.psi.PsiType;
import com.intellij.psi.PsiVariable;
import com.intellij.psi.impl.java.stubs.index.JavaAnnotationIndex;
import com.intellij.psi.search.GlobalSearchScope;
import com.intellij.psi.util.CachedValueProvider;
import com.intellij.psi.util.CachedValuesManager;
import com.intellij.psi.util.ClassUtil;
import com.intellij.psi.util.PsiModificationTracker;
import com.intellij.psi.util.PsiTreeUtil;
import com.intellij.psi.util.PsiUtil;
import com.intellij.psi.util.TypeConversionUtil;
import com.macstab.glassbox.rules.AccessDecider;
import com.macstab.glassbox.rules.AccessKind;
import com.macstab.glassbox.rules.DeclarationValidator;
import com.macstab.glassbox.rules.Diagnostics;
import com.macstab.glassbox.rules.ElementInfo;
import com.macstab.glassbox.rules.ElementKind;
import com.macstab.glassbox.rules.GlassBoxForSpec;
import com.macstab.glassbox.rules.GlassBoxSpec;
import com.macstab.glassbox.rules.Policy;
import com.macstab.glassbox.rules.Visibility;

/**
 * Decides, on the PSI, whether the GlassBox build lets test code access an element. Mirrors the
 * javac plugin: the same rule engine, the same notion of declaring, nested and subclassing test
 * classes.
 */
final class OpenedMembers {

  private static final String GLASSBOX = "com.macstab.glassbox.GlassBox";
  private static final String GLASSBOX_FOR = "com.macstab.glassbox.api.GlassBoxFor";
  private static final String GLASSBOX_FOR_LIST = "com.macstab.glassbox.api.GlassBoxFor.List";

  private OpenedMembers() {}

  /**
   * Tells whether a sealed class or interface is opened with {@code @GlassBox(unseal = true)}, so
   * the build's test copy lets tests extend or implement it.
   *
   * @param type the sealed type
   * @return {@code true} if it is unsealed for tests
   */
  static boolean unsealed(@Nullable PsiClass type) {
    Map<String, Object> values = type == null ? null : values(annotation(type, GLASSBOX));
    return values != null && Boolean.TRUE.equals(values.get("unseal"));
  }

  /**
   * Tells whether an access from test code compiles with GlassBox.
   *
   * @param place the reference that javac would reject
   * @param target the referenced member or class
   * @return {@code true} if the GlassBox build allows the access
   */
  static boolean allows(PsiElement place, PsiMember target) {
    return allows(place, target, null);
  }

  /**
   * As {@link #allows(PsiElement, PsiMember)}, for code that does not exist yet: the access it will
   * make, instead of the one {@code place} makes.
   *
   * @param place where the access is
   * @param target the member or class to be accessed
   * @param kinds how the new code accesses the target, {@code null} to read it from {@code place}
   * @return {@code true} if the GlassBox build allows the access
   */
  static boolean allows(PsiElement place, PsiMember target, @Nullable Set<AccessKind> kinds) {
    PsiClass accessing = PsiTreeUtil.getParentOfType(place, PsiClass.class, false);
    if (accessing != null) {
      return allows(place, accessing, target, kinds);
    }
    // The build checks no import, only each use of what it imports, in the class around the use:
    // the import counts as made from the classes of its file.
    PsiImportStatementBase imported =
        PsiTreeUtil.getParentOfType(place, PsiImportStatementBase.class);
    return imported != null
        && Arrays.stream(((PsiJavaFile) imported.getContainingFile()).getClasses())
            .anyMatch(topLevel -> allows(place, topLevel, target, kinds));
  }

  private static boolean allows(
      PsiElement place, PsiClass accessing, PsiMember target, @Nullable Set<AccessKind> given) {
    Policy policy = policy(place);
    String testClass = ClassUtil.getJVMClassName(outermost(accessing));
    ElementInfo element = describe(target);
    if (element == null || testClass == null) {
      return false;
    }
    Set<AccessKind> kinds = given == null ? accessKinds(place, target) : given;
    // The build tests another module against its original classes: its @GlassBox opens nothing.
    GlassBoxDeclaration glassBox =
        GlassBoxModules.opensTo(place, target) ? glassBoxDeclaration(target) : null;
    if (glassBox != null) {
      Diagnostics diagnostics = new Diagnostics(policy);
      GlassBoxSpec spec = GlassBoxSpec.parse(glassBox.values(), element, diagnostics);
      if (!opens(glassBox, target, element, diagnostics)
          || !reachable(target, spec.visibility(), accessing)) {
        return false;
      }
      for (AccessKind kind : kinds) {
        if (!AccessDecider.check(testClass, element, spec, kind, diagnostics)) {
          return false;
        }
      }
      return true;
    }
    if (!grantedByGlassBoxFor(target, element, accessing, kinds, policy)) {
      return false;
    }
    return AccessDecider.checkTestClass(testClass, element, new Diagnostics(policy));
  }

  // ---------------------------------------------------------------- @GlassBox

  /**
   * Whether the {@code @GlassBox} on the member's class selects it and the build takes it, as the
   * core's {@code Planner} does: a member annotation of its own is not looked at.
   */
  static boolean selectedByGlassBoxOnType(PsiMember target) {
    GlassBoxDeclaration declaration = glassBoxDeclaration(target);
    ElementInfo element = describe(target);
    return declaration != null
        && declaration.selectingType() != null
        && element != null
        && opens(declaration, target, element, new Diagnostics(policy(target)));
  }

  /** Whether {@code @GlassBox} opens the element, by its own annotation or one on its class. */
  static boolean openedByGlassBox(PsiMember target) {
    return glassBoxDeclaration(target) != null;
  }

  /**
   * A {@code @GlassBox} that applies to an element: its own, or a selection on its class.
   *
   * @param values the declaration's values
   * @param selectingType the class whose declaration selects the element, {@code null} for its own
   */
  private record GlassBoxDeclaration(
      Map<String, Object> values, @Nullable PsiClass selectingType) {}

  /** The {@code @GlassBox} that applies to the element: its own, or a selection on its class. */
  private static @Nullable GlassBoxDeclaration glassBoxDeclaration(PsiMember target) {
    Map<String, Object> own = values(annotation(target, GLASSBOX));
    if (own != null) {
      return new GlassBoxDeclaration(own, null);
    }
    PsiClass owner = target.getContainingClass();
    Map<String, Object> onType = owner == null ? null : values(annotation(owner, GLASSBOX));
    if (onType == null) {
      return null;
    }
    String selector =
        target instanceof PsiField
            ? "fields"
            : target instanceof PsiMethod method
                ? (method.isConstructor() ? "constructors" : "methods")
                : "types";
    return Boolean.TRUE.equals(onType.get("all")) || Boolean.TRUE.equals(onType.get(selector))
        ? new GlassBoxDeclaration(onType, owner)
        : null;
  }

  /**
   * Mirrors the core's {@code Planner}: whether the build opens the element with the declaration.
   * The policy may deny it, close it as expired or not let a type-level selection take it.
   */
  private static boolean opens(
      GlassBoxDeclaration declaration,
      PsiMember target,
      ElementInfo element,
      Diagnostics diagnostics) {
    PsiClass selectingType = declaration.selectingType();
    if (selectingType == null) {
      return DeclarationValidator.validate(
          element, GlassBoxSpec.parse(declaration.values(), element, diagnostics), diagnostics);
    }
    // The class of a member that has a binary name has one as well.
    ElementInfo type = Objects.requireNonNull(describe(selectingType));
    if (!DeclarationValidator.validate(
        type, GlassBoxSpec.parse(declaration.values(), type, diagnostics), diagnostics)) {
      return false;
    }
    // The members a selection never takes (synthetic ones, static initializers, enum
    // constructors) are no access targets of test code.
    return target instanceof PsiClass
        ? DeclarationValidator.checkTargetAllowed(element, diagnostics)
        : DeclarationValidator.checkMemberAllowed(element, diagnostics);
  }

  // ------------------------------------------------------------- @GlassBoxFor

  /**
   * The accessing class, its enclosing classes and all their superclasses: a declaration in any of
   * them grants the access, as in the javac plugin.
   */
  private static boolean grantedByGlassBoxFor(
      PsiMember target,
      ElementInfo element,
      PsiClass accessing,
      Set<AccessKind> kinds,
      Policy policy) {
    for (PsiClass current = accessing; current != null; current = enclosing(current)) {
      for (PsiClass declaring : withSuperclasses(current)) {
        for (Declaration declaration : declarations(declaring)) {
          GlassBoxForSpec spec =
              GlassBoxForSpec.parse(declaration.values(), "", new Diagnostics(policy));
          if (covers(declaration.type(), spec, target)
              && policyAllows(declaration.type(), element, new Diagnostics(policy))
              && reachable(target, spec.visibility(), accessing)
              && kinds.stream().allMatch(kind -> allows(spec, kind))) {
            return true;
          }
        }
      }
    }
    return false;
  }

  /**
   * Whether a {@code @GlassBoxFor} in the project's test code names the element, wherever the test
   * is: the use scope of a member of a sibling module reaches those tests. A public member of a
   * public class is open to every use already, so nothing is asked of the declarations for it.
   */
  static boolean openedByGlassBoxFor(PsiMember target) {
    return openedByGlassBoxFor(target, OpenedMembers::openingsInProject);
  }

  /**
   * As {@link #openedByGlassBoxFor(PsiMember)}, with the declarations taken from {@code openings}.
   * Indexing may start between the check for it and the query, which then fails: that counts as
   * indexing, with no member widened.
   */
  static boolean openedByGlassBoxFor(PsiMember target, Function<Project, List<Opening>> openings) {
    Project project = target.getProject();
    if (DumbService.isDumb(project) || isPublicApi(target)) {
      return false;
    }
    try {
      return openings.apply(project).stream()
          .anyMatch(
              opening -> opening.testCode() && covers(opening.type(), opening.spec(), target));
    } catch (IndexNotReadyException e) {
      return false;
    }
  }

  /** Whether the member and every class around it are public: any code can use it. */
  private static boolean isPublicApi(PsiMember member) {
    for (PsiMember current = member; current != null; current = current.getContainingClass()) {
      if (!current.hasModifierProperty(PsiModifier.PUBLIC)) {
        return false;
      }
    }
    return true;
  }

  /** A {@code @GlassBoxFor} of the project, parsed once, with what it selects and where it is. */
  record Opening(PsiClass type, GlassBoxForSpec spec, boolean testCode) {}

  /**
   * The {@code @GlassBoxFor} declarations of the project's classes, found through the annotation
   * index. Kept, parsed and judged as test code, until the next change, as every use scope asks for
   * them: parsing a declaration compiles its patterns.
   */
  static List<Opening> openingsInProject(Project project) {
    return CachedValuesManager.getManager(project)
        .getCachedValue(
            project,
            () -> {
              // Selecting reads only the patterns, which the policy does not touch.
              Diagnostics diagnostics = new Diagnostics(Policy.defaults());
              Set<PsiClass> seen = new HashSet<>();
              List<Opening> result = new ArrayList<>();
              for (PsiAnnotation annotation :
                  JavaAnnotationIndex.getInstance()
                      .getAnnotations(
                          "GlassBoxFor", project, GlobalSearchScope.projectScope(project))) {
                PsiClass declaring = PsiTreeUtil.getParentOfType(annotation, PsiClass.class);
                if (declaring != null && seen.add(declaring)) {
                  boolean testCode = GlassBoxErrorFilter.isTestCode(declaring.getContainingFile());
                  for (Declaration declaration : declarations(declaring)) {
                    result.add(
                        new Opening(
                            declaration.type(),
                            GlassBoxForSpec.parse(declaration.values(), "", diagnostics),
                            testCode));
                  }
                }
              }
              return CachedValueProvider.Result.create(
                  result,
                  PsiModificationTracker.MODIFICATION_COUNT,
                  VirtualFileManager.getInstance());
            });
  }

  private record Declaration(PsiClass type, Map<String, Object> values) {}

  /** The {@code @GlassBoxFor} declarations of a class, without those of its nested classes. */
  private static List<Declaration> declarations(PsiClass declaring) {
    List<Declaration> result = new ArrayList<>();
    for (PsiAnnotation annotation : glassBoxFor(declaring)) {
      Map<String, Object> values = values(annotation);
      PsiClass type = values == null ? null : typeOf(values, declaring);
      if (type != null) {
        result.add(new Declaration(type, values));
      }
    }
    for (PsiVariable variable : PsiTreeUtil.findChildrenOfType(declaring, PsiVariable.class)) {
      if (PsiTreeUtil.getParentOfType(variable, PsiClass.class, true) != declaring) {
        continue;
      }
      for (PsiAnnotation annotation : glassBoxFor(variable)) {
        Map<String, Object> values = values(annotation);
        PsiType type = variable.getType();
        if (values != null && type instanceof PsiClassType classType) {
          PsiClass resolved = classType.resolve();
          if (resolved != null) {
            result.add(new Declaration(resolved, values));
          }
        }
      }
    }
    return result;
  }

  private static List<PsiAnnotation> glassBoxFor(PsiModifierListOwner owner) {
    List<PsiAnnotation> result = new ArrayList<>();
    if (owner.getModifierList() == null) {
      return result;
    }
    for (PsiAnnotation annotation : owner.getModifierList().getAnnotations()) {
      String name = annotation.getQualifiedName();
      if (GLASSBOX_FOR.equals(name)) {
        result.add(annotation);
      } else if (GLASSBOX_FOR_LIST.equals(name)
          && annotation.findDeclaredAttributeValue("value")
              instanceof PsiArrayInitializerMemberValue array) {
        for (PsiAnnotationMemberValue item : array.getInitializers()) {
          if (item instanceof PsiAnnotation nested) {
            result.add(nested);
          }
        }
      } else if (GLASSBOX_FOR_LIST.equals(name)
          && annotation.findDeclaredAttributeValue("value") instanceof PsiAnnotation single) {
        result.add(single);
      }
    }
    return result;
  }

  private static @Nullable PsiClass typeOf(Map<String, Object> values, PsiElement context) {
    if (values.get("typeName") instanceof String binary && !binary.isBlank()) {
      return ClassUtil.findPsiClass(context.getManager(), binary.replace('$', '.'));
    }
    return values.get("type") instanceof PsiClass type ? type : null;
  }

  /** Mirrors the selection of {@code ForPlanner} in the core. */
  private static boolean covers(PsiClass declared, GlassBoxForSpec spec, PsiMember target) {
    if (target instanceof PsiClass type
        && (type.equals(declared) || PsiTreeUtil.isAncestor(type, declared, true))) {
      return true;
    }
    if (spec.inherited() && target instanceof PsiClass type && declared.isInheritor(type, true)) {
      return true;
    }
    PsiClass owner = target.getContainingClass();
    if (owner == null) {
      return false;
    }
    boolean declaredHere = owner.equals(declared);
    boolean inherited =
        spec.inherited()
            && !(target instanceof PsiMethod m && m.isConstructor())
            && !(target instanceof PsiClass)
            && declared.isInheritor(owner, true);
    if (!declaredHere && !inherited) {
      return false;
    }
    boolean all = spec.selectsAll();
    if (target instanceof PsiField field) {
      return all || matches(spec.fields(), field.getName());
    }
    if (target instanceof PsiMethod method && method.isConstructor()) {
      return declaredHere && (all || matches(spec.constructors(), parameterList(method)));
    }
    if (target instanceof PsiMethod method) {
      return all || matches(spec.methods(), method.getName());
    }
    if (target instanceof PsiClass nested) {
      return declaredHere && (all || matches(spec.types(), nested.getName()));
    }
    return false;
  }

  /**
   * Mirrors the policy checks of the core's {@code ForPlanner}: neither the declared type nor the
   * class that owns the element is denied, nor is the member.
   */
  private static boolean policyAllows(
      PsiClass declared, ElementInfo element, Diagnostics diagnostics) {
    ElementInfo type = describe(declared);
    return type != null
        && DeclarationValidator.checkTargetAllowed(type, diagnostics)
        && DeclarationValidator.checkTargetAllowed(element, diagnostics)
        && (element.kind().isType()
            || DeclarationValidator.checkMemberAllowed(element, diagnostics));
  }

  /**
   * The parameter list a {@code constructors} pattern is matched against, as the build matches it:
   * the source parameters only (no enclosing instance of an inner class), erased, fully qualified,
   * a varargs parameter as an array, for example {@code (java.lang.String, int[])}.
   */
  static String parameterList(PsiMethod method) {
    return Arrays.stream(method.getParameterList().getParameters())
        .map(parameter -> erasure(parameter.getType()))
        .collect(Collectors.joining(", ", "(", ")"));
  }

  private static String erasure(PsiType type) {
    PsiType declared = type instanceof PsiEllipsisType varargs ? varargs.toArrayType() : type;
    return TypeConversionUtil.erasure(declared).getCanonicalText();
  }

  private static boolean matches(List<Pattern> patterns, @Nullable String name) {
    return name != null && patterns.stream().anyMatch(p -> p.matcher(name).matches());
  }

  private static boolean allows(GlassBoxForSpec spec, AccessKind kind) {
    return !spec.deny().contains(kind) && (spec.allow().isEmpty() || spec.allow().contains(kind));
  }

  // ------------------------------------------------------------------ shared

  /** Tells whether the access compiles once the element has the given visibility. */
  private static boolean reachable(PsiMember target, Visibility visibility, PsiClass accessing) {
    PsiClass owner =
        target instanceof PsiClass type ? type.getContainingClass() : target.getContainingClass();
    String targetPackage = packageOf(target);
    boolean samePackage = targetPackage.equals(packageOf(accessing));
    return switch (visibility) {
      case PUBLIC -> true;
      case PACKAGE -> samePackage;
      case PROTECTED -> samePackage || isSubclassOf(accessing, owner);
      case PRIVATE -> false;
    };
  }

  /** The class around a class: the enclosing class of member, local and anonymous classes. */
  private static @Nullable PsiClass enclosing(PsiClass type) {
    return PsiTreeUtil.getParentOfType(type, PsiClass.class, true);
  }

  /** The top-level class around a class: the rules match it, as in the javac plugin. */
  private static PsiClass outermost(PsiClass type) {
    PsiClass outermost = type;
    for (PsiClass current = enclosing(type); current != null; current = enclosing(current)) {
      outermost = current;
    }
    return outermost;
  }

  private static boolean isSubclassOf(PsiClass accessing, @Nullable PsiClass owner) {
    if (owner == null) {
      return false;
    }
    for (PsiClass current = accessing; current != null; current = enclosing(current)) {
      if (current.isInheritor(owner, true)) {
        return true;
      }
    }
    return false;
  }

  private static String packageOf(PsiElement element) {
    PsiClass top = PsiUtil.getTopLevelClass(element);
    String name = top == null ? null : top.getQualifiedName();
    return name == null || name.lastIndexOf('.') < 0
        ? ""
        : name.substring(0, name.lastIndexOf('.'));
  }

  private static List<PsiClass> withSuperclasses(PsiClass type) {
    List<PsiClass> result = new ArrayList<>();
    Set<PsiClass> seen = new LinkedHashSet<>();
    for (PsiClass current = type;
        current != null && seen.add(current);
        current = current.getSuperClass()) {
      result.add(current);
    }
    return result;
  }

  private static Set<AccessKind> accessKinds(PsiElement place, PsiMember target) {
    Set<AccessKind> kinds = EnumSet.noneOf(AccessKind.class);
    PsiElement parent = place.getParent();
    if (target instanceof PsiField) {
      PsiReferenceExpression reference =
          place instanceof PsiReferenceExpression ref
              ? ref
              : PsiTreeUtil.getParentOfType(place, PsiReferenceExpression.class, false);
      if (reference != null && PsiUtil.isAccessedForWriting(reference)) {
        kinds.add(AccessKind.WRITE);
      }
      if (reference == null || PsiUtil.isAccessedForReading(reference)) {
        kinds.add(AccessKind.READ);
      }
    } else if (target instanceof PsiMethod method) {
      if (method.isConstructor()) {
        kinds.add(AccessKind.NEW);
      } else if (place instanceof PsiMethodReferenceExpression
          || parent instanceof PsiMethodReferenceExpression) {
        kinds.add(AccessKind.REFERENCE);
      } else {
        kinds.add(AccessKind.CALL);
      }
    } else {
      kinds.add(typeAccess(place));
    }
    return kinds;
  }

  /**
   * Mirrors the javac plugin: {@code NEW} for the class a {@code new} creates, {@code EXTEND} for a
   * class in an {@code extends} or {@code implements} clause, {@code REFERENCE} for any other use,
   * such as a type argument or a {@code throws} clause.
   *
   * @param reference the reference to the type
   */
  private static AccessKind typeAccess(PsiElement reference) {
    PsiNewExpression creation = PsiTreeUtil.getParentOfType(reference, PsiNewExpression.class);
    if (creation != null && creation.getClassOrAnonymousClassReference() == reference) {
      return AccessKind.NEW;
    }
    if (reference.getParent() instanceof PsiReferenceList list) {
      return switch (list.getRole()) {
        case EXTENDS_LIST, IMPLEMENTS_LIST -> AccessKind.EXTEND;
        default -> AccessKind.REFERENCE;
      };
    }
    return AccessKind.REFERENCE;
  }

  static @Nullable ElementInfo describe(PsiMember target) {
    PsiClass owner = target instanceof PsiClass type ? type : target.getContainingClass();
    String ownerName = owner == null ? null : ClassUtil.getJVMClassName(owner);
    if (ownerName == null) {
      return null;
    }
    if (target instanceof PsiRecordComponent component) {
      // The private final field the record keeps the component in, as the javac plugin sees it.
      return new ElementInfo(
          ElementKind.FIELD,
          ownerName,
          component.getName(),
          ClassUtil.getBinaryPresentation(component.getType()),
          Visibility.PRIVATE,
          ElementKind.RECORD,
          EnumSet.of(ElementInfo.Flag.FINAL));
    }
    ElementKind kind;
    String name;
    String descriptor = "";
    if (target instanceof PsiField field) {
      kind = ElementKind.FIELD;
      name = field.getName();
      descriptor = ClassUtil.getBinaryPresentation(field.getType());
    } else if (target instanceof PsiMethod method) {
      kind = method.isConstructor() ? ElementKind.CONSTRUCTOR : ElementKind.METHOD;
      name = method.isConstructor() ? "<init>" : method.getName();
      descriptor = ClassUtil.getAsmMethodSignature(method);
    } else {
      PsiClass type = (PsiClass) target;
      kind =
          type.isEnum()
              ? ElementKind.ENUM
              : type.isRecord() ? ElementKind.RECORD : ElementKind.CLASS;
      name = type.getName() == null ? "" : type.getName();
    }
    Set<ElementInfo.Flag> flags = EnumSet.noneOf(ElementInfo.Flag.class);
    if (target.hasModifierProperty(PsiModifier.STATIC)) {
      flags.add(ElementInfo.Flag.STATIC);
    }
    if (target.hasModifierProperty(PsiModifier.FINAL)) {
      flags.add(ElementInfo.Flag.FINAL);
    }
    ElementKind ownerKind =
        owner.isInterface()
            ? ElementKind.INTERFACE
            : owner.isEnum()
                ? ElementKind.ENUM
                : owner.isRecord() ? ElementKind.RECORD : ElementKind.CLASS;
    if (owner.isAnnotationType()) {
      ownerKind = ElementKind.ANNOTATION_TYPE;
    }
    if (target instanceof PsiClass type) {
      kind =
          type.isAnnotationType()
              ? ElementKind.ANNOTATION_TYPE
              : type.isInterface() ? ElementKind.INTERFACE : kind;
      PsiClass enclosing = type.getContainingClass();
      ownerKind = enclosing == null ? null : ElementKind.CLASS;
      if (PsiUtil.isLocalOrAnonymousClass(type)) {
        flags.add(ElementInfo.Flag.LOCAL_OR_ANONYMOUS);
      }
    }
    return new ElementInfo(kind, ownerName, name, descriptor, visibility(target), ownerKind, flags);
  }

  private static Visibility visibility(PsiMember member) {
    if (member.hasModifierProperty(PsiModifier.PUBLIC)) {
      return Visibility.PUBLIC;
    }
    if (member.hasModifierProperty(PsiModifier.PROTECTED)) {
      return Visibility.PROTECTED;
    }
    return member.hasModifierProperty(PsiModifier.PRIVATE)
        ? Visibility.PRIVATE
        : Visibility.PACKAGE;
  }

  private static @Nullable PsiAnnotation annotation(PsiModifierListOwner owner, String name) {
    return owner.getModifierList() == null ? null : owner.getModifierList().findAnnotation(name);
  }

  /**
   * Reads annotation values as the rule engine expects them: strings, booleans, lists of strings;
   * enum constants by name, {@code X.class} as the class ({@code int.class} as the type). {@code
   * null} if a value is not constant.
   */
  static @Nullable Map<String, Object> values(@Nullable PsiAnnotation annotation) {
    if (annotation == null) {
      return null;
    }
    Map<String, Object> values = new LinkedHashMap<>();
    for (var attribute : annotation.getParameterList().getAttributes()) {
      String name = attribute.getAttributeName();
      PsiAnnotationMemberValue value = attribute.getValue();
      Object converted = value == null ? null : value(value);
      if (converted == null) {
        return null;
      }
      values.put(name, converted);
    }
    return values;
  }

  private static @Nullable Object value(PsiAnnotationMemberValue value) {
    if (value instanceof PsiArrayInitializerMemberValue array) {
      List<String> items = new ArrayList<>();
      for (PsiAnnotationMemberValue item : array.getInitializers()) {
        Object converted = value(item);
        if (!(converted instanceof String text)) {
          return null;
        }
        items.add(text);
      }
      return items;
    }
    if (value instanceof PsiClassObjectAccessExpression classLiteral) {
      // A primitive or array type stays a type: GB0204 names it, it is no class to open.
      PsiType type = classLiteral.getOperand().getType();
      return type instanceof PsiClassType classType ? classType.resolve() : type;
    }
    if (value instanceof PsiReferenceExpression reference
        && reference.resolve() instanceof PsiEnumConstant constant) {
      return constant.getName();
    }
    if (value instanceof PsiExpression expression) {
      Object constant =
          JavaPsiFacade.getInstance(value.getProject())
              .getConstantEvaluationHelper()
              .computeConstantExpression(expression);
      return constant instanceof String
              || constant instanceof Boolean
              || constant instanceof Integer
          ? constant
          : null;
    }
    return null;
  }

  /**
   * The policy the build wrote, or the defaults before the first build; see {@link PolicyLookup}.
   */
  static Policy policy(PsiElement place) {
    return PolicyLookup.of(place);
  }

  /** The virtual-only policy lookups of a project's content roots. Visible for tests. */
  static Map<VirtualFile, PolicyLookup.VirtualPolicy> virtualPolicies(Project project) {
    return PolicyLookup.virtualPolicies(project);
  }

  /** The directories a content root's policy is looked for in. Visible for tests. */
  static List<VirtualFile> ancestorsWithinProject(VirtualFile root, Project project) {
    return PolicyLookup.ancestorsWithinProject(root, project);
  }
}
