/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.javac;

import java.io.IOException;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Deque;
import java.util.IdentityHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;

import javax.lang.model.element.Element;
import javax.lang.model.element.ElementKind;
import javax.lang.model.element.ExecutableElement;
import javax.lang.model.element.Modifier;
import javax.lang.model.element.ModuleElement;
import javax.lang.model.element.TypeElement;
import javax.lang.model.type.DeclaredType;
import javax.lang.model.type.ExecutableType;
import javax.lang.model.type.TypeKind;
import javax.lang.model.type.TypeMirror;
import javax.lang.model.util.ElementFilter;
import javax.lang.model.util.Elements;
import javax.lang.model.util.Types;

import org.jspecify.annotations.Nullable;

import com.macstab.glassbox.rules.ConflictKind;
import com.macstab.glassbox.rules.Diagnostics;
import com.macstab.glassbox.rules.GlassBoxForSpec;
import com.macstab.glassbox.rules.Names;
import com.macstab.glassbox.rules.OpenedElement;
import com.macstab.glassbox.rules.OpenedElements;
import com.macstab.glassbox.rules.Overriding;
import com.macstab.glassbox.rules.Policy;
import com.macstab.glassbox.rules.RuleId;
import com.macstab.glassbox.rules.TestCodeMessages;
import com.sun.source.tree.AnnotatedTypeTree;
import com.sun.source.tree.AnnotationTree;
import com.sun.source.tree.AssignmentTree;
import com.sun.source.tree.ClassTree;
import com.sun.source.tree.CompilationUnitTree;
import com.sun.source.tree.ExpressionTree;
import com.sun.source.tree.IdentifierTree;
import com.sun.source.tree.ImportTree;
import com.sun.source.tree.LiteralTree;
import com.sun.source.tree.MemberSelectTree;
import com.sun.source.tree.MethodTree;
import com.sun.source.tree.NewArrayTree;
import com.sun.source.tree.ParameterizedTypeTree;
import com.sun.source.tree.Tree;
import com.sun.source.tree.VariableTree;
import com.sun.source.util.JavacTask;
import com.sun.source.util.SourcePositions;
import com.sun.source.util.TreePath;
import com.sun.source.util.TreePathScanner;
import com.sun.source.util.Trees;

/**
 * Checks test code where the GlassBox source scan cannot: {@code @GlassBoxFor} declarations the
 * scan skipped, and methods that would override an opened method.
 *
 * <ul>
 *   <li>{@link RuleId#GB0205}: attribute values must be literals, because the declarations are read
 *       from the sources before they are compiled.
 *   <li>{@link RuleId#GB0204}: the declared type must be a class that can be opened: not {@code
 *       var}, a primitive, an array, a JDK class or a class of the test code itself.
 *   <li>{@link RuleId#GB0103}: on a test class, {@code type} or {@code typeName} is required.
 *   <li>{@link RuleId#GB0112}: every declaration needs a non-blank {@code reason}.
 *   <li>{@link RuleId#GB0301}: a test class declares a method with the signature of an opened
 *       method that was private (or package-private in another package); once opened, the test
 *       method overrides it and calls in the opened class dispatch to the test.
 * </ul>
 */
final class TestCodeChecker {

  private static final Pattern MODULE_IMPORT = Pattern.compile("^\\s*import\\s+module\\s");

  private final Trees trees;
  private final Elements elements;
  private final Types types;
  private final ModelElements model;
  private final Policy policy;
  private final OpenedElements opened;
  private final boolean classTypes;
  private final Set<Tree> checked = Collections.newSetFromMap(new IdentityHashMap<>());

  /**
   * @param classTypes whether the type of a class-level declaration is checked; main code is not,
   *     where GB0212 already reports the declaration
   */
  TestCodeChecker(JavacTask task, Policy policy, OpenedElements opened, boolean classTypes) {
    this.classTypes = classTypes;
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
    public Void visitClass(ClassTree tree, Void unused) {
      if (checked.add(tree) && trees.getElement(getCurrentPath()) instanceof TypeElement type) {
        for (AnnotationTree annotation : declarations(tree.getModifiers().getAnnotations())) {
          checkLiterals(annotation, Names.sourceName(elements.getBinaryName(type).toString()));
          checkReason(annotation, Names.sourceName(elements.getBinaryName(type).toString()));
          if (!hasTarget(annotation)) {
            report(
                RuleId.GB0103,
                Names.sourceName(elements.getBinaryName(type).toString()),
                "@GlassBoxFor on a test class needs type = X.class or typeName = \"...\"",
                annotation);
          } else if (classTypes) {
            checkClassType(annotation, Names.sourceName(elements.getBinaryName(type).toString()));
          }
        }
      }
      return super.visitClass(tree, unused);
    }

    @Override
    public Void visitVariable(VariableTree tree, Void unused) {
      if (checked.add(tree) && !isRecordComponentCopy(tree)) {
        for (AnnotationTree annotation : declarations(tree.getModifiers().getAnnotations())) {
          String declaration = declarationName(tree);
          checkLiterals(annotation, declaration);
          checkReason(annotation, declaration);
          checkVariableType(tree, declaration, annotation);
        }
      }
      return super.visitVariable(tree, unused);
    }

    @Override
    public Void visitMethod(MethodTree tree, Void unused) {
      if (checked.add(tree)
          && trees.getElement(getCurrentPath()) instanceof ExecutableElement method) {
        checkOverride(method, tree);
      }
      return super.visitMethod(tree, unused);
    }

    /**
     * A parameter of an implicit or compact canonical constructor: javac copies the record
     * component into it, annotations included, so the component alone is checked. Only such a copy
     * lies outside the source of its method; the origin MANDATED marks it on JDK 21 and later only.
     */
    private boolean isRecordComponentCopy(VariableTree tree) {
      if (!(getCurrentPath().getParentPath().getLeaf() instanceof MethodTree method)) {
        return false;
      }
      SourcePositions positions = trees.getSourcePositions();
      long start = positions.getStartPosition(unit, tree);
      return start < positions.getStartPosition(unit, method)
          || start > positions.getEndPosition(unit, method);
    }

    private List<AnnotationTree> declarations(List<? extends AnnotationTree> annotations) {
      List<AnnotationTree> result = new ArrayList<>();
      for (AnnotationTree annotation : annotations) {
        String name = annotationType(annotation);
        if (GlassBoxForSpec.ANNOTATION_TYPE.equals(name)) {
          result.add(annotation);
        } else if (GlassBoxForSpec.CONTAINER_TYPE.equals(name)) {
          for (ExpressionTree argument : annotation.getArguments()) {
            ExpressionTree value =
                argument instanceof AssignmentTree assignment
                    ? assignment.getExpression()
                    : argument;
            List<? extends ExpressionTree> items =
                value instanceof NewArrayTree array && array.getInitializers() != null
                    ? array.getInitializers()
                    : List.of(value);
            for (ExpressionTree item : items) {
              if (item instanceof AnnotationTree nested) {
                result.add(nested);
              }
            }
          }
        }
      }
      return result;
    }

    private @Nullable String annotationType(AnnotationTree annotation) {
      Element type =
          trees.getElement(new TreePath(getCurrentPath(), annotation.getAnnotationType()));
      return type instanceof TypeElement typeElement
          ? elements.getBinaryName(typeElement).toString()
          : null;
    }

    private void checkLiterals(AnnotationTree annotation, String declaration) {
      for (ExpressionTree argument : annotation.getArguments()) {
        if (argument instanceof AssignmentTree assignment
            && !isLiteral(assignment.getVariable().toString(), assignment.getExpression())) {
          report(
              RuleId.GB0205,
              declaration,
              TestCodeMessages.literal(assignment.getVariable().toString()),
              assignment.getExpression());
        }
      }
    }

    /**
     * A reason is always required; one that is not a literal is reported as GB0205 already. An
     * {@code accept} without a reason is reported as GB0110 only, even with {@code allowAccept =
     * false}: javac does not check {@code allowAccept}, the build scan reports GB0104 and GB0110.
     */
    private void checkReason(AnnotationTree annotation, String declaration) {
      ExpressionTree reason = null;
      boolean accepts = false;
      for (ExpressionTree argument : annotation.getArguments()) {
        AssignmentTree assignment = attribute(argument);
        String name = assignment.getVariable().toString();
        if (name.equals("reason")) {
          reason = assignment.getExpression();
        } else if (name.equals("accept")) {
          accepts =
              !(assignment.getExpression() instanceof NewArrayTree array)
                  || !array.getInitializers().isEmpty();
        }
      }
      if (reason != null
          && (!(reason instanceof LiteralTree literal)
              || !String.valueOf(literal.getValue()).isBlank())) {
        return;
      }
      if (accepts) {
        report(
            RuleId.GB0110,
            declaration,
            "accept requires a reason; add reason = \"...\"",
            annotation);
        return;
      }
      report(
          RuleId.GB0112,
          declaration,
          "a reason is required: add reason = \"why the test needs this\"",
          annotation);
    }

    /**
     * An argument of an annotation the checks see: javac has attributed the annotation and written
     * every argument as {@code name = value}, also an elided {@code value}.
     */
    private static AssignmentTree attribute(ExpressionTree argument) {
      return (AssignmentTree) argument;
    }

    private boolean isLiteral(String attribute, ExpressionTree expression) {
      if (expression instanceof NewArrayTree array) {
        return array.getInitializers() != null
            && array.getInitializers().stream().allMatch(item -> isLiteral(attribute, item));
      }
      if (expression instanceof LiteralTree) {
        return true;
      }
      if (attribute.equals("type")
          && expression instanceof MemberSelectTree select
          && select.getIdentifier().contentEquals("class")) {
        return true;
      }
      if (expression instanceof IdentifierTree || expression instanceof MemberSelectTree) {
        Element element = trees.getElement(new TreePath(getCurrentPath(), expression));
        return element != null && element.getKind() == ElementKind.ENUM_CONSTANT;
      }
      return false;
    }

    private boolean hasTarget(AnnotationTree annotation) {
      for (ExpressionTree argument : annotation.getArguments()) {
        if (argument instanceof AssignmentTree assignment) {
          String name = assignment.getVariable().toString();
          ExpressionTree expression = assignment.getExpression();
          if ((name.equals("type") && !expression.toString().equals("void.class"))
              || (name.equals("typeName") && !isBlankLiteral(expression))) {
            return true;
          }
        }
      }
      return false;
    }

    private boolean isBlankLiteral(ExpressionTree expression) {
      return expression instanceof LiteralTree literal
          && String.valueOf(literal.getValue()).isBlank();
    }

    /**
     * The {@code type = X.class} of a class-level declaration, which the scan leaves to this check
     * when it cannot open it: a class of the test code, a primitive, an array or a JDK class.
     */
    private void checkClassType(AnnotationTree annotation, String declaration) {
      for (ExpressionTree argument : annotation.getArguments()) {
        AssignmentTree assignment = attribute(argument);
        if (assignment.getVariable().toString().equals("type")) {
          // A Class value compiles only as a class literal, X.class; this check also runs after
          // javac reported any other value, and leaves that error to javac.
          if (!(assignment.getExpression() instanceof MemberSelectTree select)
              || !select.getIdentifier().contentEquals("class")) {
            return;
          }
          TypeMirror type =
              trees.getTypeMirror(new TreePath(getCurrentPath(), select.getExpression()));
          if (type.getKind() == TypeKind.VOID) {
            // void.class is the default: the declaration names its class by typeName.
            return;
          }
          if (type.getKind() != TypeKind.DECLARED) {
            report(
                RuleId.GB0204,
                declaration,
                TestCodeMessages.notAClassType(String.valueOf(type)),
                annotation);
            return;
          }
          typeProblem((TypeElement) ((DeclaredType) type).asElement(), select.getExpression())
              .ifPresent(message -> report(RuleId.GB0204, declaration, message, annotation));
        }
      }
    }

    /**
     * The binary name of the enclosing class and the variable, for example {@code
     * com.acme.T.client}.
     */
    private String declarationName(VariableTree tree) {
      TreePath current = getCurrentPath();
      while (!(current.getLeaf() instanceof ClassTree)) {
        current = current.getParentPath();
      }
      TypeElement type = (TypeElement) trees.getElement(current);
      return Names.sourceName(elements.getBinaryName(type).toString()) + "." + tree.getName();
    }

    private void checkVariableType(
        VariableTree tree, String declaration, AnnotationTree annotation) {
      if (isImplicitlyTyped(tree)) {
        report(RuleId.GB0204, declaration, TestCodeMessages.declaredType(), annotation);
        return;
      }
      TypeMirror type = trees.getTypeMirror(new TreePath(getCurrentPath(), tree.getType()));
      if (type == null || type.getKind() != TypeKind.DECLARED) {
        report(
            RuleId.GB0204,
            declaration,
            TestCodeMessages.notAClassType(String.valueOf(type)),
            annotation);
        return;
      }
      TypeElement element = (TypeElement) ((DeclaredType) type).asElement();
      Optional<String> problem = typeProblem(element, tree.getType());
      problem.ifPresent(message -> report(RuleId.GB0204, declaration, message, annotation));
    }

    private boolean isImplicitlyTyped(VariableTree tree) {
      if (tree.getType() == null) {
        return true;
      }
      SourcePositions positions = trees.getSourcePositions();
      long start = positions.getStartPosition(unit, tree.getType());
      long end = positions.getEndPosition(unit, tree.getType());
      if (start < 0 || end <= start) {
        return true;
      }
      try {
        CharSequence source = unit.getSourceFile().getCharContent(true);
        return source.subSequence((int) start, (int) end).toString().equals("var");
      } catch (IOException e) {
        return false;
      }
    }

    private Optional<String> typeProblem(TypeElement element, Tree written) {
      String name = Names.sourceName(elements.getBinaryName(element).toString());
      ModuleElement module = elements.getModuleOf(element);
      String moduleName = module == null ? "" : module.getQualifiedName().toString();
      if (moduleName.startsWith("java.") || moduleName.startsWith("jdk.")) {
        return Optional.of(TestCodeMessages.jdkClass(name));
      }
      if (trees.getPath(element) != null) {
        return Optional.of(TestCodeMessages.compiledWithTests(name));
      }
      if (hasModuleImport() && !isImportedByName(written)) {
        return Optional.of(TestCodeMessages.viaModuleImport(name));
      }
      return Optional.empty();
    }

    /** Whether the file has a Java 25 {@code import module}, which the scan does not resolve. */
    private boolean hasModuleImport() {
      for (ImportTree imported : unit.getImports()) {
        if (MODULE_IMPORT.matcher(imported.toString()).find()) {
          return true;
        }
      }
      return false;
    }

    /**
     * Whether the scan can resolve the written name without a module import: it is qualified by its
     * package, or its outermost type ({@code Client} of {@code Client.Session}) is named by a
     * single or static import, an import on demand or the package of the file. A class of {@code
     * java.lang} never gets here: it is a JDK class.
     */
    private boolean isImportedByName(Tree written) {
      Tree name = written;
      while (true) {
        if (name instanceof ParameterizedTypeTree parameterized) {
          name = parameterized.getType();
        } else if (name instanceof AnnotatedTypeTree annotated) {
          name = annotated.getUnderlyingType();
        } else if (name instanceof MemberSelectTree select) {
          name = select.getExpression();
        } else {
          break;
        }
      }
      if (!(trees.getElement(new TreePath(getCurrentPath(), name))
          instanceof TypeElement outermost)) {
        return true;
      }
      String qualified = outermost.getQualifiedName().toString();
      String enclosing = qualified.substring(0, Math.max(qualified.lastIndexOf('.'), 0));
      String packageName = unit.getPackageName() == null ? "" : unit.getPackageName().toString();
      if (enclosing.equals(packageName)) {
        return true;
      }
      for (ImportTree imported : unit.getImports()) {
        String imports = imported.getQualifiedIdentifier().toString();
        if (imports.equals(qualified) || imports.equals(enclosing + ".*")) {
          return true;
        }
      }
      return false;
    }

    /** A test method must not take over an opened method that was not overridable before. */
    private void checkOverride(ExecutableElement method, MethodTree tree) {
      if (method.getKind() != ElementKind.METHOD
          || method.getModifiers().contains(Modifier.STATIC)
          || method.getModifiers().contains(Modifier.PRIVATE)) {
        return;
      }
      TypeElement owner = (TypeElement) method.getEnclosingElement();
      for (TypeElement supertype : supertypes(owner)) {
        Optional<OpenedElement> target = openedOverridden(method, owner, supertype);
        if (target.isEmpty()) {
          continue;
        }
        boolean samePackage = elements.getPackageOf(supertype).equals(elements.getPackageOf(owner));
        if (Overriding.createdByOpening(
                target.get().element().visibility(), target.get().target(), samePackage)
            && !target.get().accept().contains(ConflictKind.OVERRIDE)) {
          report(
              RuleId.GB0301,
              target.get().element().displayName(),
              "opening this method changes virtual dispatch: "
                  + Names.sourceName(elements.getBinaryName(owner).toString())
                  + " declares the same method and overrides it once it is opened. Rename the"
                  + " test method or accept OVERRIDE with a reason",
              tree);
        }
        return;
      }
    }

    /**
     * The opened method of {@code supertype} that {@code method} overrides once it is opened. It is
     * matched like javac's override rule, by name and erased parameter types as seen from the
     * owner, not by the full descriptor of {@code method}: a covariant return type or a generic
     * parameter makes the descriptors differ although the method overrides. The access of the
     * supertype's method is not checked, since opening is what makes it overridable.
     */
    private Optional<OpenedElement> openedOverridden(
        ExecutableElement method, TypeElement owner, TypeElement supertype) {
      String ownerName = elements.getBinaryName(supertype).toString();
      List<? extends TypeMirror> parameters =
          ((ExecutableType) method.asType()).getParameterTypes();
      for (ExecutableElement candidate : ElementFilter.methodsIn(supertype.getEnclosedElements())) {
        if (candidate.getSimpleName().contentEquals(method.getSimpleName())
            && !candidate.getModifiers().contains(Modifier.STATIC)
            && sameErasedParameters(parameters, owner, candidate)) {
          Optional<OpenedElement> target =
              opened.method(
                  ownerName, candidate.getSimpleName().toString(), model.descriptor(candidate));
          if (target.isPresent()) {
            return target;
          }
        }
      }
      return Optional.empty();
    }

    private boolean sameErasedParameters(
        List<? extends TypeMirror> parameters, TypeElement owner, ExecutableElement candidate) {
      List<? extends TypeMirror> inherited =
          ((ExecutableType) types.asMemberOf((DeclaredType) owner.asType(), candidate))
              .getParameterTypes();
      if (inherited.size() != parameters.size()) {
        return false;
      }
      for (int i = 0; i < parameters.size(); i++) {
        if (!types.isSameType(types.erasure(parameters.get(i)), types.erasure(inherited.get(i)))) {
          return false;
        }
      }
      return true;
    }

    /** All superclasses and superinterfaces of a type, nearest first, each once. */
    private List<TypeElement> supertypes(TypeElement type) {
      Set<TypeElement> seen = new LinkedHashSet<>();
      Deque<TypeElement> queue = new ArrayDeque<>(directSupertypes(type));
      while (!queue.isEmpty()) {
        TypeElement next = queue.removeFirst();
        if (seen.add(next)) {
          queue.addAll(directSupertypes(next));
        }
      }
      return List.copyOf(seen);
    }

    private List<TypeElement> directSupertypes(TypeElement type) {
      List<TypeElement> direct = new ArrayList<>();
      for (TypeMirror mirror : types.directSupertypes(type.asType())) {
        direct.add((TypeElement) ((DeclaredType) mirror).asElement());
      }
      return direct;
    }

    private void report(RuleId rule, String element, String message, Tree tree) {
      Diagnostics diagnostics = new Diagnostics(policy);
      diagnostics.report(rule, element, message);
      DiagnosticReporter.print(trees, unit, tree, diagnostics);
    }
  }
}
