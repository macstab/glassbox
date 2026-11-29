/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.jdt.fixes;

import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Set;

import org.eclipse.jdt.core.dom.ASTNode;
import org.eclipse.jdt.core.dom.ASTVisitor;
import org.eclipse.jdt.core.dom.ArrayCreation;
import org.eclipse.jdt.core.dom.Block;
import org.eclipse.jdt.core.dom.CastExpression;
import org.eclipse.jdt.core.dom.CatchClause;
import org.eclipse.jdt.core.dom.CompilationUnit;
import org.eclipse.jdt.core.dom.Expression;
import org.eclipse.jdt.core.dom.ExpressionStatement;
import org.eclipse.jdt.core.dom.IBinding;
import org.eclipse.jdt.core.dom.IMethodBinding;
import org.eclipse.jdt.core.dom.ITypeBinding;
import org.eclipse.jdt.core.dom.IVariableBinding;
import org.eclipse.jdt.core.dom.ImportDeclaration;
import org.eclipse.jdt.core.dom.MethodInvocation;
import org.eclipse.jdt.core.dom.Modifier;
import org.eclipse.jdt.core.dom.ParenthesizedExpression;
import org.eclipse.jdt.core.dom.SimpleName;
import org.eclipse.jdt.core.dom.Statement;
import org.eclipse.jdt.core.dom.StringLiteral;
import org.eclipse.jdt.core.dom.TryStatement;
import org.eclipse.jdt.core.dom.Type;
import org.eclipse.jdt.core.dom.TypeLiteral;
import org.eclipse.jdt.core.dom.UnionType;
import org.eclipse.jdt.core.dom.VariableDeclarationFragment;
import org.eclipse.jdt.core.dom.VariableDeclarationStatement;
import org.eclipse.jdt.core.dom.rewrite.ListRewrite;
import org.jspecify.annotations.Nullable;

/**
 * Turns reflective access to private members into plain Java on the Eclipse DOM, the same shapes as
 * the IntelliJ plugin: Spring's {@code ReflectionTestUtils}, the {@code FieldUtils}, {@code
 * MethodUtils} and {@code ConstructorUtils} of commons-lang3, the {@code Whitebox} of Mockito and
 * PowerMock, and the JDK pattern ({@code getDeclaredField}, {@code getDeclaredMethod}, {@code
 * getDeclaredConstructor}, {@code Class.forName} with {@code setAccessible(true)}) for fields,
 * methods, constructors, private nested classes and enums.
 */
public final class ReflectionRewriter {

  /** Finds a type by its binary name, for {@code Class.forName}. */
  @FunctionalInterface
  public interface Types {
    /**
     * Finds a type.
     *
     * @param binaryName for example {@code com.acme.Calc$Rate}
     * @return the type, or {@code null}
     */
    @Nullable ITypeBinding find(String binaryName);
  }

  /**
   * A recognized reflective access.
   *
   * @param targets what the direct access needs opened: the member and the classes around it that a
   *     test cannot name
   * @param anchor the reflective code, before it is replaced
   * @param receiver the object or class the access goes through, if it is a variable of the test
   * @param apply records the changes in the session
   */
  public record Rewrite(
      List<IBinding> targets, ASTNode anchor, @Nullable Expression receiver, Runnable apply) {}

  private static final String SPRING = "org.springframework.test.util.ReflectionTestUtils";
  private static final String FIELD_UTILS = "org.apache.commons.lang3.reflect.FieldUtils";
  private static final String METHOD_UTILS = "org.apache.commons.lang3.reflect.MethodUtils";
  private static final String CONSTRUCTOR_UTILS =
      "org.apache.commons.lang3.reflect.ConstructorUtils";
  private static final Set<String> WHITEBOX =
      Set.of("org.mockito.internal.util.reflection.Whitebox", "org.powermock.reflect.Whitebox");
  private static final Set<String> HANDLES =
      Set.of(
          "java.lang.reflect.Field",
          "java.lang.reflect.Method",
          "java.lang.reflect.Constructor",
          "java.lang.reflect.AccessibleObject",
          "java.lang.reflect.Executable",
          "java.lang.Class");
  private static final Set<String> REFLECTIVE_EXCEPTIONS =
      Set.of(
          "java.lang.ReflectiveOperationException",
          "java.lang.NoSuchFieldException",
          "java.lang.NoSuchMethodException",
          "java.lang.IllegalAccessException",
          "java.lang.InstantiationException",
          "java.lang.ClassNotFoundException",
          "java.lang.reflect.InvocationTargetException");

  private final Session session;
  private final Types types;

  /**
   * Creates a rewriter for one unit.
   *
   * @param session the changes of the test unit
   * @param types finds types by name
   */
  public ReflectionRewriter(Session session, Types types) {
    this.session = session;
    this.types = types;
  }

  /**
   * The rewrite of the reflective access at {@code call}, if it is one this class understands.
   *
   * @param call a method call
   * @return the rewrite, or {@code null}
   */
  public @Nullable Rewrite find(MethodInvocation call) {
    IMethodBinding method = call.resolveMethodBinding();
    if (method == null) {
      return null;
    }
    String owner = method.getDeclaringClass().getErasure().getQualifiedName();
    List<Expression> args = arguments(call);
    String name = method.getName();
    if (owner.equals(SPRING)) {
      return switch (name) {
        case "setField" ->
            args.size() >= 3 ? write(call, args.get(0), string(args.get(1)), args.get(2)) : null;
        case "getField" -> args.size() == 2 ? read(call, args.get(0), string(args.get(1))) : null;
        case "invokeMethod" ->
            args.size() >= 2
                ? invoke(call, args.get(0), string(args.get(1)), args.subList(2, args.size()))
                : null;
        default -> null;
      };
    }
    if (owner.equals(FIELD_UTILS)) {
      return switch (name) {
        case "readField", "readDeclaredField", "readStaticField", "readDeclaredStaticField" ->
            args.size() >= 2 ? read(call, args.get(0), string(args.get(1))) : null;
        case "writeField", "writeDeclaredField", "writeStaticField", "writeDeclaredStaticField" ->
            args.size() >= 3 ? write(call, args.get(0), string(args.get(1)), args.get(2)) : null;
        default -> null;
      };
    }
    if (owner.equals(METHOD_UTILS) && name.startsWith("invoke")) {
      int nameIndex = args.size() > 2 && isBoolean(args.get(1)) ? 2 : 1;
      return args.size() > nameIndex
          ? invoke(
              call,
              args.get(0),
              string(args.get(nameIndex)),
              args.subList(nameIndex + 1, args.size()))
          : null;
    }
    if (owner.equals(CONSTRUCTOR_UTILS) && name.equals("invokeConstructor") && !args.isEmpty()) {
      return construct(call, args.get(0), args.subList(1, args.size()));
    }
    if (WHITEBOX.contains(owner)) {
      return switch (name) {
        case "setInternalState" ->
            args.size() == 3 ? write(call, args.get(0), string(args.get(1)), args.get(2)) : null;
        case "getInternalState" ->
            args.size() == 2 ? read(call, args.get(0), string(args.get(1))) : null;
        case "invokeMethod" ->
            args.size() >= 2 && string(args.get(1)) != null
                ? invoke(call, args.get(0), string(args.get(1)), args.subList(2, args.size()))
                : null;
        case "invokeConstructor" ->
            !args.isEmpty() ? construct(call, args.get(0), args.subList(1, args.size())) : null;
        default -> null;
      };
    }
    return HANDLES.contains(owner) ? jdk(call) : null;
  }

  // ------------------------------------------------------------------ JDK

  /** A member found by name through the JDK reflection API. */
  private record Found(IBinding member, ITypeBinding owner) {}

  /** One use of a reflective handle and the plain Java that replaces it. */
  private record Use(Expression node, String text, IBinding target) {}

  private @Nullable Rewrite jdk(MethodInvocation call) {
    VariableDeclarationFragment variable = null;
    MethodInvocation lookup = null;
    Expression qualifier = call.getExpression();
    if (call.getParent() instanceof VariableDeclarationFragment fragment
        && fragment.getInitializer() == call) {
      variable = fragment;
      lookup = call;
    } else if (qualifier instanceof SimpleName name
        && name.resolveBinding() instanceof IVariableBinding binding
        && !binding.isField()
        && declarationOf(call, binding) instanceof VariableDeclarationFragment fragment
        && fragment.getInitializer() instanceof MethodInvocation init) {
      variable = fragment;
      lookup = init;
    } else if (qualifier instanceof MethodInvocation chained) {
      lookup = chained;
    }
    Found found = lookup == null ? null : lookup(lookup);
    if (found == null) {
      return null;
    }
    if (variable != null) {
      return replaceAllUses(variable, found);
    }
    Use use = useOf(call, found);
    return use == null ? null : rewrite(List.of(use), List.of(), call);
  }

  private @Nullable Found lookup(MethodInvocation lookup) {
    String name = lookup.getName().getIdentifier();
    List<Expression> args = arguments(lookup);
    if (name.equals("forName") && !args.isEmpty()) {
      String binary = string(args.get(0));
      ITypeBinding type = binary == null ? null : types.find(binary);
      return type == null ? null : new Found(type, type);
    }
    ITypeBinding owner = classOf(lookup.getExpression());
    if (owner == null) {
      return null;
    }
    return switch (name) {
      case "getDeclaredField", "getField" -> {
        String field = args.size() == 1 ? string(args.get(0)) : null;
        IVariableBinding found =
            field == null ? null : field(owner, field, name.equals("getField"));
        yield found == null ? null : new Found(found, owner);
      }
      case "getDeclaredMethod", "getMethod" -> {
        IMethodBinding found =
            args.isEmpty() ? null : methodByTypes(owner, string(args.get(0)), classes(args, 1));
        yield found == null ? null : new Found(found, owner);
      }
      case "getDeclaredConstructor", "getConstructor" -> {
        IMethodBinding found = constructorByTypes(owner, classes(args, 0));
        yield found == null ? null : new Found(found, owner);
      }
      default -> null;
    };
  }

  private @Nullable Rewrite replaceAllUses(VariableDeclarationFragment variable, Found found) {
    IVariableBinding binding = variable.resolveBinding();
    ASTNode scope = variable.getParent().getParent();
    if (binding == null
        || !(variable.getParent() instanceof VariableDeclarationStatement declaration)) {
      return null;
    }
    List<Use> uses = new ArrayList<>();
    List<Statement> removals = new ArrayList<>();
    boolean[] unknown = {false};
    scope.accept(
        new ASTVisitor() {
          @Override
          public boolean visit(SimpleName name) {
            if (name.getParent() == variable || !binding.isEqualTo(name.resolveBinding())) {
              return false;
            }
            if (!(name.getParent() instanceof MethodInvocation use)
                || use.getExpression() != name) {
              unknown[0] = true;
              return false;
            }
            String method = use.getName().getIdentifier();
            if (method.equals("setAccessible") || method.equals("trySetAccessible")) {
              if (use.getParent() instanceof ExpressionStatement statement) {
                removals.add(statement);
              } else {
                unknown[0] = true;
              }
              return false;
            }
            Use replacement = useOf(use, found);
            if (replacement == null) {
              unknown[0] = true;
            } else {
              uses.add(replacement);
            }
            return false;
          }
        });
    if (unknown[0] || uses.isEmpty()) {
      return null;
    }
    List<Statement> all = new ArrayList<>(removals);
    if (declaration.fragments().size() == 1) {
      all.add(declaration);
    }
    return rewrite(uses, all, variable);
  }

  private @Nullable Use useOf(MethodInvocation use, Found found) {
    String name = use.getName().getIdentifier();
    List<Expression> args = arguments(use);
    IBinding member = found.member();
    if (member instanceof IVariableBinding field) {
      if (name.startsWith("get") && args.size() == 1) {
        return new Use(use, target(field, args.get(0)) + "." + field.getName(), field);
      }
      if (name.startsWith("set")
          && args.size() == 2
          && use.getParent() instanceof ExpressionStatement) {
        return new Use(
            use,
            target(field, args.get(0)) + "." + field.getName() + " = " + session.text(args.get(1)),
            field);
      }
      return null;
    }
    if (member instanceof IMethodBinding method && method.isConstructor()) {
      return name.equals("newInstance")
          ? new Use(
              use,
              "new " + session.typeName(found.owner()) + "(" + spread(method, args, 0) + ")",
              method)
          : null;
    }
    if (member instanceof IMethodBinding method) {
      return name.equals("invoke") && !args.isEmpty()
          ? new Use(
              use,
              target(method, args.get(0))
                  + "."
                  + method.getName()
                  + "("
                  + spread(method, args, 1)
                  + ")",
              method)
          : null;
    }
    if (member instanceof ITypeBinding type) {
      if (name.equals("getEnumConstants") && args.isEmpty() && type.isEnum()) {
        return new Use(use, session.typeName(type) + ".values()", type);
      }
      if ((name.equals("getDeclaredConstructor") || name.equals("getConstructor"))
          && use.getParent() instanceof MethodInvocation creation
          && creation.getExpression() == use
          && creation.getName().getIdentifier().equals("newInstance")) {
        IMethodBinding constructor = constructorByTypes(type, classes(args, 0));
        if (constructor != null) {
          return new Use(
              creation,
              "new " + session.typeName(type) + "(" + texts(arguments(creation)) + ")",
              constructor);
        }
      }
    }
    return null;
  }

  // ---------------------------------------------------------- one call

  private @Nullable Rewrite read(MethodInvocation call, Expression target, @Nullable String name) {
    ITypeBinding owner = classOf(target);
    IVariableBinding field = owner == null || name == null ? null : field(owner, name, true);
    return field == null
        ? null
        : rewrite(
            List.of(new Use(call, target(field, target) + "." + name, field)), List.of(), call);
  }

  private @Nullable Rewrite write(
      MethodInvocation call, Expression target, @Nullable String name, Expression value) {
    ITypeBinding owner = classOf(target);
    IVariableBinding field = owner == null || name == null ? null : field(owner, name, true);
    if (field == null
        || Modifier.isFinal(field.getModifiers())
        || !(call.getParent() instanceof ExpressionStatement)) {
      return null;
    }
    String text = target(field, target) + "." + name + " = " + session.text(value);
    return rewrite(List.of(new Use(call, text, field)), List.of(), call);
  }

  private @Nullable Rewrite invoke(
      MethodInvocation call, Expression target, @Nullable String name, List<Expression> args) {
    ITypeBinding owner = classOf(target);
    IMethodBinding method =
        owner == null || name == null ? null : methodByCount(owner, name, args.size());
    if (method == null) {
      return null;
    }
    String text = target(method, target) + "." + name + "(" + texts(args) + ")";
    return rewrite(List.of(new Use(call, text, method)), List.of(), call);
  }

  private @Nullable Rewrite construct(
      MethodInvocation call, Expression type, List<Expression> args) {
    ITypeBinding owner = classOf(type);
    IMethodBinding constructor = null;
    if (owner != null) {
      for (IMethodBinding candidate : owner.getDeclaredMethods()) {
        if (candidate.isConstructor() && candidate.getParameterTypes().length == args.size()) {
          if (constructor != null) {
            return null;
          }
          constructor = candidate;
        }
      }
    }
    if (constructor == null) {
      return null;
    }
    String text = "new " + session.typeName(owner) + "(" + texts(args) + ")";
    return rewrite(List.of(new Use(call, text, constructor)), List.of(), call);
  }

  // ------------------------------------------------------------- the edit

  private Rewrite rewrite(List<Use> uses, List<Statement> removals, ASTNode anchor) {
    Expression receiver = null;
    if (anchor instanceof MethodInvocation call && !call.arguments().isEmpty()) {
      receiver = (Expression) call.arguments().get(0);
    }
    List<IBinding> targets = new ArrayList<>();
    for (Use use : uses) {
      for (IBinding target : withClasses(use.target())) {
        if (targets.stream().noneMatch(t -> t.isEqualTo(target))) {
          targets.add(target);
        }
      }
    }
    return new Rewrite(
        targets,
        anchor,
        receiver,
        () -> {
          Set<ASTNode> replaced = Collections.newSetFromMap(new IdentityHashMap<>());
          for (Use use : uses) {
            ASTNode node = outer(use.node(), use.target());
            replaced.add(use.node());
            Expression created =
                (Expression)
                    session
                        .rewrite()
                        .createStringPlaceholder(use.text(), ASTNode.METHOD_INVOCATION);
            session.rewrite().replace(node, created, null);
          }
          for (Statement statement : removals) {
            replaced.add(statement);
            session.rewrite().remove(statement, null);
          }
          unwrapTry(anchor, replaced);
          dropImports(replaced);
        });
  }

  /** The node to replace: the call, or a cast around it that the direct access makes redundant. */
  private static ASTNode outer(Expression node, IBinding target) {
    ASTNode current = node;
    while (current.getParent() instanceof ParenthesizedExpression parenthesized) {
      current = parenthesized;
    }
    if (current.getParent() instanceof CastExpression cast) {
      ITypeBinding castType = cast.getType().resolveBinding();
      ITypeBinding valueType =
          target instanceof IVariableBinding field
              ? field.getType()
              : target instanceof IMethodBinding method && !method.isConstructor()
                  ? method.getReturnType()
                  : null;
      if (castType != null
          && valueType != null
          && (castType.getErasure().isEqualTo(valueType.getErasure())
              || (valueType.isPrimitive()
                  && castType.getQualifiedName().equals(boxed(valueType.getName()))))) {
        return cast;
      }
    }
    return node;
  }

  /** A {@code try} that only caught reflection exceptions and no longer can is unwrapped. */
  private void unwrapTry(ASTNode anchor, Set<ASTNode> replaced) {
    TryStatement tryStatement = null;
    for (ASTNode current = anchor; current != null; current = current.getParent()) {
      if (current instanceof TryStatement found) {
        tryStatement = found;
        break;
      }
    }
    if (tryStatement == null
        || tryStatement.getFinally() != null
        || !tryStatement.resources().isEmpty()
        || !(tryStatement.getParent() instanceof Block parent)) {
      return;
    }
    for (Object item : tryStatement.catchClauses()) {
      Type type = ((CatchClause) item).getException().getType();
      List<Type> caught = new ArrayList<>();
      if (type instanceof UnionType union) {
        for (Object alternative : union.types()) {
          caught.add((Type) alternative);
        }
      } else {
        caught.add(type);
      }
      for (Type alternative : caught) {
        ITypeBinding binding = alternative.resolveBinding();
        if (binding == null || !REFLECTIVE_EXCEPTIONS.contains(binding.getQualifiedName())) {
          return;
        }
      }
    }
    if (containsOtherReflection(tryStatement.getBody(), replaced)) {
      return;
    }
    ListRewrite statements = session.rewrite().getListRewrite(parent, Block.STATEMENTS_PROPERTY);
    for (Object item : tryStatement.getBody().statements()) {
      Statement statement = (Statement) item;
      if (!replaced.contains(statement)) {
        statements.insertBefore(session.rewrite().createMoveTarget(statement), tryStatement, null);
      }
    }
    statements.remove(tryStatement, null);
  }

  private static boolean containsOtherReflection(Block body, Set<ASTNode> replaced) {
    boolean[] found = {false};
    body.accept(
        new ASTVisitor() {
          @Override
          public boolean preVisit2(ASTNode node) {
            return !replaced.contains(node);
          }

          @Override
          public boolean visit(MethodInvocation call) {
            IMethodBinding method = call.resolveMethodBinding();
            String owner =
                method == null ? "" : method.getDeclaringClass().getErasure().getQualifiedName();
            if (owner.startsWith("java.lang.reflect.") || owner.equals("java.lang.Class")) {
              found[0] = true;
            }
            return true;
          }
        });
    return found[0];
  }

  /** Imports of the reflection utilities that no remaining code uses are dropped. */
  private void dropImports(Set<ASTNode> replaced) {
    CompilationUnit unit = session.unit();
    for (Object item : unit.imports()) {
      ImportDeclaration declaration = (ImportDeclaration) item;
      if (declaration.isStatic() || declaration.isOnDemand()) {
        continue;
      }
      String name = declaration.getName().getFullyQualifiedName();
      if (!name.equals(SPRING)
          && !name.equals(FIELD_UTILS)
          && !name.equals(METHOD_UTILS)
          && !name.equals(CONSTRUCTOR_UTILS)
          && !WHITEBOX.contains(name)
          && !HANDLES.contains(name)) {
        continue;
      }
      String simple = name.substring(name.lastIndexOf('.') + 1);
      boolean[] used = {false};
      unit.accept(
          new ASTVisitor() {
            @Override
            public boolean preVisit2(ASTNode node) {
              return !replaced.contains(node) && !(node instanceof ImportDeclaration);
            }

            @Override
            public boolean visit(SimpleName simpleName) {
              if (simpleName.getIdentifier().equals(simple)) {
                used[0] = true;
              }
              return true;
            }
          });
      if (!used[0]) {
        session.removeImport(name);
      }
    }
  }

  // ------------------------------------------------------------- helpers

  /** The member and the non-public classes around it, which a test must be able to name. */
  private static List<IBinding> withClasses(IBinding target) {
    List<IBinding> result = new ArrayList<>();
    result.add(target);
    ITypeBinding owner = target instanceof ITypeBinding type ? type : Openers.owner(target);
    for (ITypeBinding current = owner; current != null; current = current.getDeclaringClass()) {
      if (current != target && !Modifier.isPublic(current.getModifiers())) {
        result.add(current.getErasure());
      }
    }
    return result;
  }

  private String target(IBinding member, Expression target) {
    ITypeBinding owner = Openers.owner(member);
    if (Modifier.isStatic(member.getModifiers()) || isClassValue(target)) {
      return owner == null ? session.text(target) : session.typeName(owner);
    }
    return target instanceof SimpleName || target instanceof MethodInvocation
        ? session.text(target)
        : "(" + session.text(target) + ")";
  }

  private static boolean isClassValue(Expression expression) {
    ITypeBinding type = expression.resolveTypeBinding();
    return expression instanceof TypeLiteral
        || (type != null && type.getErasure().getQualifiedName().equals("java.lang.Class"));
  }

  private @Nullable ITypeBinding classOf(@Nullable Expression expression) {
    Expression stripped = expression;
    while (stripped instanceof ParenthesizedExpression parenthesized) {
      stripped = parenthesized.getExpression();
    }
    if (stripped == null) {
      return null;
    }
    if (stripped instanceof TypeLiteral literal) {
      return literal.getType().resolveBinding();
    }
    if (stripped instanceof MethodInvocation call
        && call.getName().getIdentifier().equals("getClass")
        && call.getExpression() != null) {
      return call.getExpression().resolveTypeBinding();
    }
    if (stripped instanceof MethodInvocation call
        && call.getName().getIdentifier().equals("forName")
        && !call.arguments().isEmpty()) {
      String binary = string((Expression) call.arguments().get(0));
      return binary == null ? null : types.find(binary);
    }
    ITypeBinding type = stripped.resolveTypeBinding();
    if (type != null
        && type.getErasure().getQualifiedName().equals("java.lang.Class")
        && type.getTypeArguments().length == 1) {
      ITypeBinding argument = type.getTypeArguments()[0];
      return argument.isWildcardType() ? null : argument;
    }
    return type;
  }

  private static @Nullable IVariableBinding field(
      ITypeBinding owner, String name, boolean inherited) {
    for (ITypeBinding current = owner;
        current != null;
        current = inherited ? current.getSuperclass() : null) {
      for (IVariableBinding field : current.getDeclaredFields()) {
        if (field.getName().equals(name)) {
          return field;
        }
      }
    }
    return null;
  }

  private static @Nullable IMethodBinding methodByTypes(
      ITypeBinding owner, @Nullable String name, @Nullable List<ITypeBinding> parameters) {
    if (name == null || parameters == null) {
      return null;
    }
    for (IMethodBinding method : owner.getDeclaredMethods()) {
      if (method.getName().equals(name) && matches(method, parameters)) {
        return method;
      }
    }
    return null;
  }

  private static @Nullable IMethodBinding constructorByTypes(
      ITypeBinding owner, @Nullable List<ITypeBinding> parameters) {
    if (parameters == null) {
      return null;
    }
    for (IMethodBinding method : owner.getDeclaredMethods()) {
      if (method.isConstructor() && matches(method, parameters)) {
        return method;
      }
    }
    return null;
  }

  private static boolean matches(IMethodBinding method, List<ITypeBinding> parameters) {
    ITypeBinding[] declared = method.getParameterTypes();
    if (declared.length != parameters.size()) {
      return false;
    }
    for (int i = 0; i < declared.length; i++) {
      if (!declared[i].getErasure().isEqualTo(parameters.get(i).getErasure())) {
        return false;
      }
    }
    return true;
  }

  private static @Nullable IMethodBinding methodByCount(
      ITypeBinding owner, String name, int count) {
    IMethodBinding single = null;
    for (ITypeBinding current = owner; current != null; current = current.getSuperclass()) {
      for (IMethodBinding method : current.getDeclaredMethods()) {
        if (method.getName().equals(name) && method.getParameterTypes().length == count) {
          if (single != null) {
            return null;
          }
          single = method;
        }
      }
    }
    return single;
  }

  private static @Nullable List<ITypeBinding> classes(List<Expression> args, int from) {
    List<ITypeBinding> result = new ArrayList<>();
    for (int i = from; i < args.size(); i++) {
      if (!(args.get(i) instanceof TypeLiteral literal)
          || literal.getType().resolveBinding() == null) {
        return null;
      }
      result.add(literal.getType().resolveBinding());
    }
    return result;
  }

  private String spread(IMethodBinding method, List<Expression> args, int from) {
    if (args.size() == from + 1
        && args.get(from) instanceof ArrayCreation creation
        && creation.getInitializer() != null
        && method.getParameterTypes().length != 1) {
      List<Expression> items = new ArrayList<>();
      for (Object item : creation.getInitializer().expressions()) {
        items.add((Expression) item);
      }
      return texts(items);
    }
    return texts(args.subList(Math.min(from, args.size()), args.size()));
  }

  private String texts(List<Expression> args) {
    List<String> texts = new ArrayList<>();
    for (Expression arg : args) {
      texts.add(session.text(arg));
    }
    return String.join(", ", texts);
  }

  private static List<Expression> arguments(MethodInvocation call) {
    List<Expression> result = new ArrayList<>();
    for (Object arg : call.arguments()) {
      result.add((Expression) arg);
    }
    return result;
  }

  private static @Nullable String string(Expression expression) {
    return expression instanceof StringLiteral literal ? literal.getLiteralValue() : null;
  }

  private static boolean isBoolean(Expression expression) {
    ITypeBinding type = expression.resolveTypeBinding();
    return type != null
        && (type.getName().equals("boolean")
            || type.getQualifiedName().equals("java.lang.Boolean"));
  }

  private static @Nullable ASTNode declarationOf(ASTNode node, IVariableBinding binding) {
    return node.getRoot() instanceof CompilationUnit unit ? unit.findDeclaringNode(binding) : null;
  }

  private static String boxed(String primitive) {
    return switch (primitive) {
      case "int" -> "java.lang.Integer";
      case "char" -> "java.lang.Character";
      default -> "java.lang." + Character.toUpperCase(primitive.charAt(0)) + primitive.substring(1);
    };
  }
}
