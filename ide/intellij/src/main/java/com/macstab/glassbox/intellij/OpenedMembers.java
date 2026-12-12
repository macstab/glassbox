/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.intellij;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import org.jetbrains.annotations.Nullable;

import com.intellij.openapi.module.Module;
import com.intellij.openapi.module.ModuleUtilCore;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.project.ProjectUtil;
import com.intellij.openapi.roots.ModuleRootManager;
import com.intellij.openapi.util.Key;
import com.intellij.openapi.vfs.VfsUtilCore;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.psi.JavaPsiFacade;
import com.intellij.psi.PsiAnnotation;
import com.intellij.psi.PsiAnnotationMemberValue;
import com.intellij.psi.PsiArrayInitializerMemberValue;
import com.intellij.psi.PsiClass;
import com.intellij.psi.PsiClassObjectAccessExpression;
import com.intellij.psi.PsiClassType;
import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiEnumConstant;
import com.intellij.psi.PsiExpression;
import com.intellij.psi.PsiField;
import com.intellij.psi.PsiMember;
import com.intellij.psi.PsiMethod;
import com.intellij.psi.PsiMethodCallExpression;
import com.intellij.psi.PsiMethodReferenceExpression;
import com.intellij.psi.PsiModifier;
import com.intellij.psi.PsiModifierListOwner;
import com.intellij.psi.PsiNewExpression;
import com.intellij.psi.PsiReferenceExpression;
import com.intellij.psi.PsiReferenceList;
import com.intellij.psi.PsiType;
import com.intellij.psi.PsiVariable;
import com.intellij.psi.util.ClassUtil;
import com.intellij.psi.util.PsiTreeUtil;
import com.intellij.psi.util.PsiUtil;
import com.intellij.psi.util.TypeConversionUtil;
import com.macstab.glassbox.rules.AccessDecider;
import com.macstab.glassbox.rules.AccessKind;
import com.macstab.glassbox.rules.Diagnostics;
import com.macstab.glassbox.rules.ElementInfo;
import com.macstab.glassbox.rules.ElementKind;
import com.macstab.glassbox.rules.GlassBoxForSpec;
import com.macstab.glassbox.rules.GlassBoxSpec;
import com.macstab.glassbox.rules.GlassBoxWorkDir;
import com.macstab.glassbox.rules.Policy;
import com.macstab.glassbox.rules.PolicyFiles;
import com.macstab.glassbox.rules.PolicyJson;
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
    PsiClass accessing = PsiTreeUtil.getParentOfType(place, PsiClass.class, false);
    PsiClass topLevel = PsiUtil.getTopLevelClass(place);
    if (accessing == null || topLevel == null || topLevel.getQualifiedName() == null) {
      return false;
    }
    Policy policy = policy(place);
    String testClass = ClassUtil.getJVMClassName(topLevel);
    ElementInfo element = describe(target);
    if (element == null || testClass == null) {
      return false;
    }
    Set<AccessKind> kinds = accessKinds(place, target);
    Map<String, Object> glassBox = glassBoxDeclaration(target);
    if (glassBox != null) {
      Diagnostics diagnostics = new Diagnostics(policy);
      GlassBoxSpec spec = GlassBoxSpec.parse(glassBox, element, diagnostics);
      if (!reachable(target, spec.visibility(), accessing)) {
        return false;
      }
      for (AccessKind kind : kinds) {
        if (!AccessDecider.check(testClass, element, spec, kind, diagnostics)) {
          return false;
        }
      }
      return true;
    }
    if (!grantedByGlassBoxFor(target, accessing, kinds, policy)) {
      return false;
    }
    return AccessDecider.checkTestClass(testClass, element, new Diagnostics(policy));
  }

  // ---------------------------------------------------------------- @GlassBox

  /** Whether {@code @GlassBox} opens the element, by its own annotation or one on its class. */
  static boolean openedByGlassBox(PsiMember target) {
    return glassBoxDeclaration(target) != null;
  }

  /** The {@code @GlassBox} that opens the element: its own, or a selection on its class. */
  private static @Nullable Map<String, Object> glassBoxDeclaration(PsiMember target) {
    Map<String, Object> own = values(annotation(target, GLASSBOX));
    if (own != null) {
      return own;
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
        ? onType
        : null;
  }

  // ------------------------------------------------------------- @GlassBoxFor

  /**
   * The accessing class, its enclosing classes and all their superclasses: a declaration in any of
   * them grants the access, as in the javac plugin.
   */
  private static boolean grantedByGlassBoxFor(
      PsiMember target, PsiClass accessing, Set<AccessKind> kinds, Policy policy) {
    for (PsiClass current = accessing; current != null; current = enclosing(current)) {
      for (PsiClass declaring : withSuperclasses(current)) {
        for (Declaration declaration : declarations(declaring)) {
          GlassBoxForSpec spec =
              GlassBoxForSpec.parse(declaration.values(), "", new Diagnostics(policy));
          if (covers(declaration.type(), spec, target)
              && reachable(target, spec.visibility(), accessing)
              && kinds.stream().allMatch(kind -> allows(spec, kind))) {
            return true;
          }
        }
      }
    }
    return false;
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
      String parameters =
          Arrays.stream(method.getParameterList().getParameters())
              .map(parameter -> erasure(parameter.getType()))
              .collect(Collectors.joining(", ", "(", ")"));
      return declaredHere && (all || matches(spec.constructors(), parameters));
    }
    if (target instanceof PsiMethod method) {
      return all || matches(spec.methods(), method.getName());
    }
    if (target instanceof PsiClass nested) {
      return declaredHere && (all || matches(spec.types(), nested.getName()));
    }
    return false;
  }

  private static String erasure(PsiType type) {
    return TypeConversionUtil.erasure(type).getCanonicalText();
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
    } else if (PsiTreeUtil.getParentOfType(place, PsiNewExpression.class, false) != null
        && !(parent instanceof PsiMethodCallExpression)) {
      kinds.add(AccessKind.NEW);
    } else if (PsiTreeUtil.getParentOfType(place, PsiReferenceList.class, false) != null) {
      kinds.add(AccessKind.EXTEND);
    } else {
      kinds.add(AccessKind.REFERENCE);
    }
    return kinds;
  }

  static @Nullable ElementInfo describe(PsiMember target) {
    PsiClass owner = target instanceof PsiClass type ? type : target.getContainingClass();
    String ownerName = owner == null ? null : ClassUtil.getJVMClassName(owner);
    if (ownerName == null) {
      return null;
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
   * enum constants by name, {@code X.class} as the class. {@code null} if a value is not constant.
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
      return classLiteral.getOperand().getType() instanceof PsiClassType type
          ? type.resolve()
          : null;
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
   * The policy a content root's virtual-only lookup last found, with the {@code policy.json} files
   * it was found among and their own modification stamps at the time: unchanged, the cached policy
   * is still current, whatever else changed on the virtual file system meanwhile.
   */
  record VirtualPolicy(List<VirtualFile> files, List<Long> stamps, @Nullable Policy policy) {}

  /** Held by the project, so a closed project takes its entries with it. */
  private static final Key<Map<VirtualFile, VirtualPolicy>> VIRTUAL_POLICIES =
      Key.create("glassbox.virtualPolicies");

  /** The virtual-only lookups of a project's content roots. Visible for tests. */
  static Map<VirtualFile, VirtualPolicy> virtualPolicies(Project project) {
    Map<VirtualFile, VirtualPolicy> policies = project.getUserData(VIRTUAL_POLICIES);
    if (policies == null) {
      // Two threads may each make one; the later wins and the other lookup is repeated once.
      policies = new ConcurrentHashMap<>();
      project.putUserData(VIRTUAL_POLICIES, policies);
    }
    return policies;
  }

  /**
   * The policy the build wrote, or the defaults before the first build. A content root backed by a
   * local file, such as a Gradle one-module-per-source-set import's nested {@code src/test} below
   * the project directory the build writes {@code build/glassbox/policy.json} to (a custom build
   * directory too, see {@link GlassBoxWorkDir}), asks {@link PolicyFiles#near}: the same cached
   * lookup the javac plugin and the other IDEs use, walking up from the root itself. A content root
   * the virtual file system only has (in memory, remote) walks up on the virtual file system
   * instead, never above the project base directory or the first ancestor with a build file (before
   * the first build, that walk would otherwise reach the home directory and pull it into the
   * virtual file system), cached per content root until the virtual file system changes.
   */
  static Policy policy(PsiElement place) {
    Module module = ModuleUtilCore.findModuleForPsiElement(place);
    if (module == null) {
      return Policy.defaults();
    }
    for (VirtualFile root : ModuleRootManager.getInstance(module).getContentRoots()) {
      Path onDisk = root.getFileSystem().getNioPath(root);
      if (onDisk != null) {
        // The trailing "." makes PolicyFiles.near, which starts from a file's own directory, start
        // at onDisk itself: the virtual file system of a local root mirrors the disk below it, so
        // there is nothing left for the virtual fallback to find that this did not already see.
        Policy found = PolicyFiles.near(onDisk.resolve("."));
        if (!Policy.defaults().equals(found)) {
          return found;
        }
        continue;
      }
      Policy virtual = virtualPolicy(root, module.getProject());
      if (virtual != null) {
        return virtual;
      }
    }
    return Policy.defaults();
  }

  /**
   * The policy a content root sees only on the virtual file system, cached by the {@code
   * policy.json} files the lookup visits and their own modification stamps: an edit anywhere else
   * on the virtual file system leaves both unchanged, so it reuses the cached policy instead of
   * rereading and reparsing a file that did not change. Locating those files (cheap VFS lookups, no
   * content read) still happens on every call, so a build's first {@code policy.json}, or one
   * written to another work directory candidate, is still found without waiting for anything to
   * expire.
   */
  private static @Nullable Policy virtualPolicy(VirtualFile root, Project project) {
    List<VirtualFile> files = new ArrayList<>();
    for (VirtualFile dir : ancestorsWithinProject(root, project)) {
      VirtualFile file = policyFileOf(dir);
      if (file != null) {
        files.add(file);
      }
    }
    List<Long> stamps = files.stream().map(VirtualFile::getModificationStamp).toList();
    Map<VirtualFile, VirtualPolicy> policies = virtualPolicies(project);
    VirtualPolicy cached = policies.get(root);
    if (cached != null && cached.files().equals(files) && cached.stamps().equals(stamps)) {
      return cached.policy();
    }
    Policy found = null;
    for (VirtualFile file : files) {
      found = readPolicy(file);
      if (found != null) {
        break;
      }
    }
    policies.put(root, new VirtualPolicy(files, stamps, found));
    return found;
  }

  /**
   * The ancestors of {@code root}, nearest first, up to and including the project base directory or
   * the first one with a build file, whichever comes first: never further up, into directories
   * outside the project. Visible for tests.
   */
  static List<VirtualFile> ancestorsWithinProject(VirtualFile root, Project project) {
    List<VirtualFile> result = new ArrayList<>();
    VirtualFile base = ProjectUtil.guessProjectDir(project);
    for (VirtualFile dir = root; dir != null; dir = dir.getParent()) {
      result.add(dir);
      if (dir.equals(base) || hasBuildFile(dir)) {
        break;
      }
    }
    return result;
  }

  private static boolean hasBuildFile(VirtualFile dir) {
    return dir.findChild("build.gradle.kts") != null
        || dir.findChild("build.gradle") != null
        || dir.findChild("pom.xml") != null;
  }

  /**
   * The first {@code policy.json} among {@code dir}'s own work directory candidates (the same ones
   * {@link GlassBoxWorkDir#candidates} tries, on the virtual file system), {@code null} if it has
   * none.
   */
  private static @Nullable VirtualFile policyFileOf(VirtualFile dir) {
    for (VirtualFile work : virtualWorkDirs(dir)) {
      VirtualFile file = work.findChild("policy.json");
      if (file != null && !file.isDirectory()) {
        return file;
      }
    }
    return null;
  }

  /** The last version of the content of each policy file that was already warned about. */
  private static final Map<String, Long> WARNED = new ConcurrentHashMap<>();

  /** Logs once per file and content: every content root and every reparse reads the file again. */
  private static void warnOnce(VirtualFile file, String warning) {
    // One entry per file, replaced by each new version: bounded by the number of policy files, not
    // by the number of edits.
    Long previous = WARNED.put(file.getPath(), file.getModificationStamp());
    if (previous == null || previous != file.getModificationStamp()) {
      com.intellij.openapi.diagnostic.Logger.getInstance(OpenedMembers.class)
          .warn(file.getPath() + ": " + warning);
    }
  }

  /** {@code file}'s policy; {@code null} if it cannot be read, the defaults if it is invalid. */
  private static @Nullable Policy readPolicy(VirtualFile file) {
    try {
      return PolicyJson.read(VfsUtilCore.loadText(file), warning -> warnOnce(file, warning));
    } catch (java.io.IOException e) {
      return null;
    } catch (IllegalArgumentException e) {
      return Policy.defaults();
    }
  }

  /**
   * The work directory candidates directly below {@code dir}, on the virtual file system: the
   * defaults first, then every other direct subdirectory's own {@code glassbox} directory, newest
   * (by its own timestamp) first.
   */
  private static List<VirtualFile> virtualWorkDirs(VirtualFile dir) {
    List<VirtualFile> result = new ArrayList<>();
    for (String location : GlassBoxWorkDir.DEFAULTS) {
      VirtualFile candidate = dir.findFileByRelativePath(location);
      if (candidate != null && candidate.isDirectory()) {
        result.add(candidate);
      }
    }
    List<VirtualFile> custom = new ArrayList<>();
    for (VirtualFile child : dir.getChildren()) {
      if (!child.isDirectory()) {
        continue;
      }
      VirtualFile candidate = child.findChild("glassbox");
      if (candidate != null && candidate.isDirectory() && !result.contains(candidate)) {
        custom.add(candidate);
      }
    }
    custom.sort(java.util.Comparator.comparingLong(VirtualFile::getTimeStamp).reversed());
    result.addAll(custom);
    return result;
  }
}
