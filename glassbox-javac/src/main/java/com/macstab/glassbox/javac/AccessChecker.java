/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.javac;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

import javax.lang.model.element.AnnotationMirror;
import javax.lang.model.element.Element;
import javax.lang.model.element.ElementKind;
import javax.lang.model.element.ExecutableElement;
import javax.lang.model.element.Modifier;
import javax.lang.model.element.NestingKind;
import javax.lang.model.element.PackageElement;
import javax.lang.model.element.TypeElement;
import javax.lang.model.element.VariableElement;
import javax.lang.model.type.ArrayType;
import javax.lang.model.type.DeclaredType;
import javax.lang.model.type.TypeKind;
import javax.lang.model.type.TypeMirror;
import javax.lang.model.util.Elements;
import javax.lang.model.util.Types;

import org.jspecify.annotations.Nullable;

import com.macstab.glassbox.rules.AccessDecider;
import com.macstab.glassbox.rules.AccessKind;
import com.macstab.glassbox.rules.Diagnostics;
import com.macstab.glassbox.rules.ElementInfo;
import com.macstab.glassbox.rules.Names;
import com.macstab.glassbox.rules.OpenedElement;
import com.macstab.glassbox.rules.OpenedElements;
import com.macstab.glassbox.rules.Policy;
import com.macstab.glassbox.rules.RuleId;
import com.macstab.glassbox.rules.Visibility;
import com.sun.source.tree.AnnotatedTypeTree;
import com.sun.source.tree.AssignmentTree;
import com.sun.source.tree.ClassTree;
import com.sun.source.tree.CompilationUnitTree;
import com.sun.source.tree.CompoundAssignmentTree;
import com.sun.source.tree.ExpressionTree;
import com.sun.source.tree.IdentifierTree;
import com.sun.source.tree.ImportTree;
import com.sun.source.tree.MemberReferenceTree;
import com.sun.source.tree.MemberSelectTree;
import com.sun.source.tree.MethodInvocationTree;
import com.sun.source.tree.NewClassTree;
import com.sun.source.tree.PackageTree;
import com.sun.source.tree.ParameterizedTypeTree;
import com.sun.source.tree.ParenthesizedTree;
import com.sun.source.tree.Tree;
import com.sun.source.tree.UnaryTree;
import com.sun.source.util.JavacTask;
import com.sun.source.util.TreePath;
import com.sun.source.util.TreePathScanner;
import com.sun.source.util.Trees;

/**
 * Checks every access of the compiled code to an opened element.
 *
 * <p>An access is checked only if it needs the opening, that is, if the original visibility would
 * not allow it. The accessing class is the innermost class around the access; lambdas belong to
 * their class. The project rules are applied to the top-level class around the access.
 *
 * <ul>
 *   <li>{@code @GlassBox}: the project rules and the element's rules decide ({@link RuleId#GB0202},
 *       {@link RuleId#GB0206}).
 *   <li>{@code @GlassBoxFor}: the accessing class, one of its enclosing classes or one of their
 *       superclasses must have declared it ({@link RuleId#GB0201}); then the declaration's access
 *       kinds and the project rules decide.
 *   <li>A Quarkus test class (annotated, annotated through a meta-annotation, a subclass of one, or
 *       nested in one): {@link RuleId#GB0213} instead, because Quarkus loads the application
 *       classes itself, not the opened copies.
 * </ul>
 */
final class AccessChecker {

  /** Matched by name: Quarkus is not a dependency. */
  private static final Set<String> QUARKUS_TEST_ANNOTATIONS =
      Set.of(
          "io.quarkus.test.junit.QuarkusTest",
          "io.quarkus.test.junit.QuarkusIntegrationTest",
          "io.quarkus.test.junit.main.QuarkusMainTest",
          "io.quarkus.test.component.QuarkusComponentTest");

  private final Trees trees;
  private final Elements elements;
  private final Types types;
  private final ModelElements model;
  private final Policy policy;
  private final OpenedElements opened;

  /** The elements each tree was checked for: a member access also checks its qualifying type. */
  private final Map<Tree, Set<Element>> checked = new IdentityHashMap<>();

  AccessChecker(JavacTask task, Policy policy, OpenedElements opened) {
    this.trees = Trees.instance(task);
    this.elements = task.getElements();
    this.types = task.getTypes();
    this.model = new ModelElements(elements, types);
    this.policy = policy;
    this.opened = opened;
  }

  void check(CompilationUnitTree unit, TypeElement type) {
    TreePath path = trees.getPath(type);
    if (path == null || path.getCompilationUnit() != unit) {
      return;
    }
    new Scanner(unit).scan(path, null);
  }

  private final class Scanner extends TreePathScanner<Void, Void> {
    private final CompilationUnitTree unit;

    Scanner(CompilationUnitTree unit) {
      this.unit = unit;
    }

    @Override
    public Void visitImport(ImportTree tree, Void unused) {
      // Imports are checked at their use sites.
      return null;
    }

    @Override
    public Void visitPackage(PackageTree tree, Void unused) {
      return null;
    }

    @Override
    public Void visitIdentifier(IdentifierTree tree, Void unused) {
      checkReference();
      return super.visitIdentifier(tree, unused);
    }

    @Override
    public Void visitMemberSelect(MemberSelectTree tree, Void unused) {
      checkReference();
      return super.visitMemberSelect(tree, unused);
    }

    /** The created type is always written, so the type check covers it as a qualifying type. */
    @Override
    public Void visitNewClass(NewClassTree tree, Void unused) {
      Element constructor = trees.getElement(getCurrentPath());
      if (constructor instanceof ExecutableElement executable) {
        check(executable, List.of(AccessKind.NEW));
      }
      return super.visitNewClass(tree, unused);
    }

    @Override
    public Void visitMemberReference(MemberReferenceTree tree, Void unused) {
      Element target = trees.getElement(getCurrentPath());
      if (target instanceof ExecutableElement executable) {
        boolean constructor = executable.getKind() == ElementKind.CONSTRUCTOR;
        check(executable, List.of(constructor ? AccessKind.NEW : AccessKind.REFERENCE));
        checkQualifyingType(tree.getQualifierExpression());
      }
      return super.visitMemberReference(tree, unused);
    }

    private void checkReference() {
      Element element = trees.getElement(getCurrentPath());
      if (element == null) {
        return;
      }
      Tree leaf = getCurrentPath().getLeaf();
      Tree parent = getCurrentPath().getParentPath().getLeaf();
      if (element instanceof TypeElement) {
        check(element, List.of(typeAccess(getCurrentPath())));
      } else if (element instanceof VariableElement field
          && (field.getKind() == ElementKind.FIELD
              || field.getKind() == ElementKind.ENUM_CONSTANT)) {
        check(field, fieldAccess(getCurrentPath()));
        checkQualifyingType(element);
      } else if (element instanceof ExecutableElement executable
          && parent instanceof MethodInvocationTree invocation
          && invocation.getMethodSelect() == leaf) {
        // super(...) and this(...) resolve to the constructor.
        boolean constructor = executable.getKind() == ElementKind.CONSTRUCTOR;
        check(executable, List.of(constructor ? AccessKind.NEW : AccessKind.CALL));
        checkQualifyingType(element);
      }
    }

    /**
     * javac accepts a member access only if the type the member is selected from is accessible (JLS
     * 6.6.1): the type of the qualifier, or for a bare name the type of its static import. An
     * opened type is used there without its name being written, for example in {@code
     * client.session().close()}, so it is checked as a {@code reference}. A qualifier that names a
     * type is checked as written; a bare name found in an enclosing class has that class as its
     * qualifying type.
     */
    private void checkQualifyingType(Element member) {
      Tree leaf = getCurrentPath().getLeaf();
      if (leaf instanceof MemberSelectTree select) {
        checkQualifyingType(select.getExpression());
      } else if (member.getModifiers().contains(Modifier.STATIC)) {
        TypeElement imported = staticImportOf(member);
        if (imported != null) {
          check(imported, List.of(AccessKind.REFERENCE));
        }
      }
    }

    private void checkQualifyingType(ExpressionTree qualifier) {
      TreePath path = new TreePath(getCurrentPath(), qualifier);
      if (isSuper(qualifier)
          || isThis(qualifier)
          || trees.getElement(path) instanceof TypeElement) {
        return;
      }
      TypeMirror type = trees.getTypeMirror(path);
      while (type instanceof ArrayType array) {
        type = array.getComponentType();
      }
      if (type instanceof DeclaredType declared) {
        check((TypeElement) declared.asElement(), List.of(AccessKind.REFERENCE));
      }
    }

    /**
     * The type whose static import makes a bare name refer to the member, or {@code null} if a
     * class around the access has the member itself.
     */
    private @Nullable TypeElement staticImportOf(Element member) {
      TypeMirror declaring = types.erasure(member.getEnclosingElement().asType());
      for (TypeElement enclosing = accessingClass(getCurrentPath());
          enclosing != null;
          enclosing = enclosingType(enclosing)) {
        if (types.isSubtype(types.erasure(enclosing.asType()), declaring)) {
          return null;
        }
      }
      TreePath unitPath = new TreePath(unit);
      for (ImportTree imported : unit.getImports()) {
        // Every import is qualified: a.B, a.B.m or a.B.*.
        MemberSelectTree select = (MemberSelectTree) imported.getQualifiedIdentifier();
        if (imported.isStatic()
            && (select.getIdentifier().contentEquals(member.getSimpleName())
                || select.getIdentifier().contentEquals("*"))
            && trees.getElement(
                    new TreePath(new TreePath(unitPath, imported), select.getExpression()))
                instanceof TypeElement type
            && elements.getAllMembers(type).contains(member)) {
          return type;
        }
      }
      return null;
    }

    /**
     * The written type is the extended or created one also when it carries type arguments or type
     * annotations: {@code extends Client.Handler<String>}, {@code new Client.@A Handler<>()}.
     */
    private AccessKind typeAccess(TreePath path) {
      TreePath parentPath = path.getParentPath();
      Tree leaf = path.getLeaf();
      Tree parent = parentPath.getLeaf();
      while (parent instanceof ParameterizedTypeTree parameterized
              && parameterized.getType() == leaf
          // A type below an annotated type is its underlying type; the annotations are no types.
          || parent instanceof AnnotatedTypeTree) {
        leaf = parent;
        parentPath = parentPath.getParentPath();
        parent = parentPath.getLeaf();
      }
      if (parent instanceof NewClassTree creation && creation.getIdentifier() == leaf) {
        return AccessKind.NEW;
      }
      if (parent instanceof ClassTree declaration
          && (declaration.getExtendsClause() == leaf
              || declaration.getImplementsClause().contains(leaf))) {
        return AccessKind.EXTEND;
      }
      return AccessKind.REFERENCE;
    }

    /** Parentheses do not change the access: {@code (client.retries) = 3} writes the field. */
    private List<AccessKind> fieldAccess(TreePath path) {
      TreePath parentPath = path.getParentPath();
      Tree leaf = path.getLeaf();
      while (parentPath.getLeaf() instanceof ParenthesizedTree) {
        leaf = parentPath.getLeaf();
        parentPath = parentPath.getParentPath();
      }
      Tree parent = parentPath.getLeaf();
      if (parent instanceof AssignmentTree assignment && assignment.getVariable() == leaf) {
        return List.of(AccessKind.WRITE);
      }
      if (parent instanceof CompoundAssignmentTree compound && compound.getVariable() == leaf) {
        return List.of(AccessKind.READ, AccessKind.WRITE);
      }
      if (parent instanceof UnaryTree unary
          && switch (unary.getKind()) {
            case PREFIX_INCREMENT, PREFIX_DECREMENT, POSTFIX_INCREMENT, POSTFIX_DECREMENT -> true;
            default -> false;
          }) {
        return List.of(AccessKind.READ, AccessKind.WRITE);
      }
      return List.of(AccessKind.READ);
    }

    private void check(Element element, List<AccessKind> kinds) {
      Tree leaf = getCurrentPath().getLeaf();
      if (!checked.computeIfAbsent(leaf, unused -> new HashSet<>()).add(element)) {
        return;
      }
      Optional<OpenedElement> found = lookup(element);
      if (found.isEmpty()) {
        return;
      }
      TypeElement accessing = accessingClass(getCurrentPath());
      if (accessing == null) {
        return;
      }
      OpenedElement target = found.get();
      if (originallyAccessible(
          element, target.element().visibility(), accessing, getCurrentPath())) {
        return;
      }
      Diagnostics diagnostics = new Diagnostics(policy);
      String quarkusTest = quarkusTestAnnotation(accessing);
      if (quarkusTest != null) {
        diagnostics.report(
            RuleId.GB0213,
            target.element(),
            "@"
                + quarkusTest
                + " loads the application classes itself and cannot see opened members in"
                + " GlassBox 2.0.0; move the access into a plain JUnit test");
        DiagnosticReporter.print(trees, unit, leaf, diagnostics);
        return;
      }
      for (AccessKind kind : kinds) {
        if (!decide(target, accessing, kind, diagnostics)) {
          break;
        }
      }
      DiagnosticReporter.print(trees, unit, leaf, diagnostics);
    }
  }

  /**
   * The simple name of the Quarkus test annotation that makes the class, or one of its enclosing
   * classes, a Quarkus test, or {@code null}. JUnit finds the extension on superclasses and through
   * meta-annotations, so both count; lambdas, anonymous and nested classes of a Quarkus test run in
   * the application class loader of that test.
   */
  private @Nullable String quarkusTestAnnotation(TypeElement accessing) {
    for (TypeElement current = accessing; current != null; current = enclosingType(current)) {
      Set<Element> seen = new HashSet<>();
      for (TypeElement type = current; type != null; type = superclass(type)) {
        String found = quarkusTestAnnotation(type, seen);
        if (found != null) {
          return found;
        }
      }
    }
    return null;
  }

  /**
   * Looks through the annotations of an element and their annotations; {@code seen} ends cycles.
   */
  private @Nullable String quarkusTestAnnotation(Element annotated, Set<Element> seen) {
    for (AnnotationMirror annotation : annotated.getAnnotationMirrors()) {
      TypeElement type = (TypeElement) annotation.getAnnotationType().asElement();
      if (QUARKUS_TEST_ANNOTATIONS.contains(type.getQualifiedName().toString())) {
        return type.getSimpleName().toString();
      }
      if (seen.add(type)) {
        String found = quarkusTestAnnotation(type, seen);
        if (found != null) {
          return found;
        }
      }
    }
    return null;
  }

  private @Nullable TypeElement superclass(TypeElement type) {
    TypeMirror superclass = type.getSuperclass();
    return superclass.getKind() == TypeKind.DECLARED
        ? (TypeElement) ((DeclaredType) superclass).asElement()
        : null;
  }

  private boolean decide(
      OpenedElement target, TypeElement accessing, AccessKind kind, Diagnostics diagnostics) {
    String topLevel = binaryName(outermost(accessing));
    ElementInfo element = target.element();
    if (target.origin() == OpenedElement.Origin.GLASSBOX) {
      return AccessDecider.check(
          topLevel, element, target.access(), target.allow(), target.deny(), kind, diagnostics);
    }
    List<OpenedElement.Grant> covering = new ArrayList<>();
    for (OpenedElement.Grant grant : target.grants()) {
      if (covers(grant.testClass(), accessing)) {
        covering.add(grant);
      }
    }
    if (covering.isEmpty()) {
      diagnostics.report(
          RuleId.GB0201,
          element,
          "is "
              + element.visibility().keyword()
              + "; "
              + Names.sourceName(binaryName(namedClass(accessing)))
              + " has no @GlassBoxFor for "
              + Names.sourceName(element.ownerName())
              + " (declared by "
              + target.grants().stream()
                  .map(grant -> Names.sourceName(grant.testClass()))
                  .collect(Collectors.joining(", "))
              + ")");
      return false;
    }
    if (covering.stream().noneMatch(grant -> grant.allows(kind))) {
      diagnostics.report(
          RuleId.GB0206,
          element,
          kind.name().toLowerCase(Locale.ROOT)
              + " access is not allowed by the @GlassBoxFor of "
              + covering.stream()
                  .map(grant -> Names.sourceName(grant.testClass()))
                  .collect(Collectors.joining(", ")));
      return false;
    }
    return AccessDecider.checkTestClass(topLevel, element, diagnostics);
  }

  /**
   * The class that can carry a {@code @GlassBoxFor} for an access: the innermost class outside any
   * local or anonymous class, the class the source scan takes as the declaring class.
   */
  private static TypeElement namedClass(TypeElement accessing) {
    TypeElement named = accessing;
    for (TypeElement current = accessing; current != null; current = enclosingType(current)) {
      if (current.getNestingKind() == NestingKind.LOCAL
          || current.getNestingKind() == NestingKind.ANONYMOUS) {
        named = enclosingType(current);
      }
    }
    return named;
  }

  /** The declaring test class, everything nested in it and all their subclasses are covered. */
  private boolean covers(String declaringClass, TypeElement accessing) {
    TypeElement declaring = elements.getTypeElement(Names.sourceName(declaringClass));
    for (TypeElement current = accessing; current != null; current = enclosingType(current)) {
      if (binaryName(current).equals(declaringClass)) {
        return true;
      }
      if (declaring != null
          && types.isSubtype(types.erasure(current.asType()), types.erasure(declaring.asType()))) {
        return true;
      }
    }
    return false;
  }

  /** Tells whether the access compiles without the opening, as javac decides it. */
  private boolean originallyAccessible(
      Element element, Visibility original, TypeElement accessing, TreePath path) {
    TypeElement owner =
        element instanceof TypeElement type
            ? enclosingType(type)
            : (TypeElement) element.getEnclosingElement();
    return switch (original) {
      case PUBLIC -> true;
      case PRIVATE -> owner != null && outermost(owner).equals(outermost(accessing));
      case PACKAGE -> packageOf(element).equals(packageOf(accessing));
      case PROTECTED -> {
        if (packageOf(element).equals(packageOf(accessing))) {
          yield true;
        }
        for (TypeElement current = accessing; current != null; current = enclosingType(current)) {
          if (owner != null
              && types.isSubtype(types.erasure(current.asType()), types.erasure(owner.asType()))
              && protectedAccessAllowed(element, current, path)) {
            yield true;
          }
        }
        yield false;
      }
    };
  }

  /**
   * Outside the package, a protected member needs more than a subclass (JLS 6.6.2): an instance
   * member is reached through a qualifier of the subclass type, and a constructor only by {@code
   * super(...)} or an anonymous class body, which has a constructor of its own.
   */
  private boolean protectedAccessAllowed(Element element, TypeElement subclass, TreePath path) {
    Tree leaf = path.getLeaf();
    if (element.getKind() == ElementKind.CONSTRUCTOR) {
      return leaf instanceof IdentifierTree;
    }
    if (element instanceof TypeElement || element.getModifiers().contains(Modifier.STATIC)) {
      return true;
    }
    ExpressionTree qualifier = null;
    if (leaf instanceof MemberSelectTree select) {
      qualifier = select.getExpression();
    } else if (leaf instanceof MemberReferenceTree reference) {
      qualifier = reference.getQualifierExpression();
    }
    if (qualifier == null || isSuper(qualifier)) {
      return true;
    }
    TypeMirror qualifierType = trees.getTypeMirror(new TreePath(path, qualifier));
    return types.isSubtype(types.erasure(qualifierType), types.erasure(subclass.asType()));
  }

  /** Bare {@code super} or the qualified {@code Type.super}. */
  private static boolean isSuper(ExpressionTree tree) {
    return isKeyword(tree, "super");
  }

  /** Bare {@code this} or the qualified {@code Outer.this}: a class around the access. */
  private static boolean isThis(ExpressionTree tree) {
    return isKeyword(tree, "this");
  }

  private static boolean isKeyword(ExpressionTree tree, String keyword) {
    return tree instanceof IdentifierTree identifier && identifier.getName().contentEquals(keyword)
        || tree instanceof MemberSelectTree select && select.getIdentifier().contentEquals(keyword);
  }

  private Optional<OpenedElement> lookup(Element element) {
    if (element instanceof TypeElement type) {
      return opened.type(binaryName(type));
    }
    TypeElement owner = (TypeElement) element.getEnclosingElement();
    String ownerName = binaryName(owner);
    if (element instanceof VariableElement field) {
      return opened.field(ownerName, field.getSimpleName().toString());
    }
    ExecutableElement method = (ExecutableElement) element;
    if (method.getKind() != ElementKind.CONSTRUCTOR) {
      return opened.method(ownerName, method.getSimpleName().toString(), model.descriptor(method));
    }
    String descriptor = model.descriptor(method);
    Optional<OpenedElement> found = opened.method(ownerName, "<init>", descriptor);
    TypeElement outer = enclosingType(owner);
    if (found.isEmpty()
        && outer != null
        && owner.getNestingKind() == NestingKind.MEMBER
        && !owner.getModifiers().contains(Modifier.STATIC)) {
      // The class file of an inner class passes the enclosing instance as first parameter.
      String withOuter = "(L" + binaryName(outer).replace('.', '/') + ";" + descriptor.substring(1);
      found = opened.method(ownerName, "<init>", withOuter);
    }
    return found;
  }

  private @Nullable TypeElement accessingClass(TreePath path) {
    for (TreePath current = path; current != null; current = current.getParentPath()) {
      if (current.getLeaf() instanceof ClassTree) {
        Element element = trees.getElement(current);
        if (element instanceof TypeElement type) {
          return type;
        }
      }
    }
    return null;
  }

  private static @Nullable TypeElement enclosingType(TypeElement type) {
    for (Element current = type.getEnclosingElement();
        current != null;
        current = current.getEnclosingElement()) {
      if (current instanceof TypeElement enclosing) {
        return enclosing;
      }
      if (current instanceof PackageElement) {
        return null;
      }
    }
    return null;
  }

  private static TypeElement outermost(TypeElement type) {
    TypeElement current = type;
    for (TypeElement next = enclosingType(current); next != null; next = enclosingType(next)) {
      current = next;
    }
    return current;
  }

  private String packageOf(Element element) {
    return elements.getPackageOf(element).getQualifiedName().toString();
  }

  private String binaryName(TypeElement type) {
    return elements.getBinaryName(type).toString();
  }
}
