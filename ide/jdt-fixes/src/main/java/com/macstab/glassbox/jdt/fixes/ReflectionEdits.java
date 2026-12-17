/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.jdt.fixes;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Set;

import org.eclipse.jdt.core.dom.ASTNode;
import org.eclipse.jdt.core.dom.ASTVisitor;
import org.eclipse.jdt.core.dom.ArrayCreation;
import org.eclipse.jdt.core.dom.Block;
import org.eclipse.jdt.core.dom.BooleanLiteral;
import org.eclipse.jdt.core.dom.CastExpression;
import org.eclipse.jdt.core.dom.CatchClause;
import org.eclipse.jdt.core.dom.CharacterLiteral;
import org.eclipse.jdt.core.dom.ClassInstanceCreation;
import org.eclipse.jdt.core.dom.Expression;
import org.eclipse.jdt.core.dom.ExpressionStatement;
import org.eclipse.jdt.core.dom.IBinding;
import org.eclipse.jdt.core.dom.IMethodBinding;
import org.eclipse.jdt.core.dom.ITypeBinding;
import org.eclipse.jdt.core.dom.IVariableBinding;
import org.eclipse.jdt.core.dom.ImportDeclaration;
import org.eclipse.jdt.core.dom.InfixExpression;
import org.eclipse.jdt.core.dom.MethodInvocation;
import org.eclipse.jdt.core.dom.Modifier;
import org.eclipse.jdt.core.dom.NullLiteral;
import org.eclipse.jdt.core.dom.NumberLiteral;
import org.eclipse.jdt.core.dom.ParenthesizedExpression;
import org.eclipse.jdt.core.dom.SimpleName;
import org.eclipse.jdt.core.dom.Statement;
import org.eclipse.jdt.core.dom.StringLiteral;
import org.eclipse.jdt.core.dom.ThrowStatement;
import org.eclipse.jdt.core.dom.TryStatement;
import org.eclipse.jdt.core.dom.Type;
import org.eclipse.jdt.core.dom.TypeDeclarationStatement;
import org.eclipse.jdt.core.dom.TypeLiteral;
import org.eclipse.jdt.core.dom.UnionType;
import org.eclipse.jdt.core.dom.VariableDeclarationFragment;
import org.eclipse.jdt.core.dom.VariableDeclarationStatement;
import org.eclipse.jdt.core.dom.rewrite.ListRewrite;
import org.jspecify.annotations.Nullable;

import com.macstab.glassbox.jdt.fixes.ReflectionRewriter.Rewrite;
import com.macstab.glassbox.jdt.fixes.ReflectionRewriter.Types;
import com.macstab.glassbox.jdt.fixes.ReflectionRewriter.Use;

/**
 * Builds the edit for a reflective access that {@link ReflectionRewriter} recognized: the plain
 * Java that replaces one call or every use of a reflection handle, the {@code try} it unwraps and
 * the imports it drops.
 */
final class ReflectionEdits {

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

  ReflectionEdits(Session session, Types types) {
    this.session = session;
    this.types = types;
  }

  // ---------------------------------------------------------- one call

  @Nullable Rewrite read(MethodInvocation call, Expression target, @Nullable String name) {
    ITypeBinding owner = ReflectionRewriter.classOf(target, types);
    IVariableBinding field =
        owner == null || name == null ? null : ReflectionRewriter.field(owner, name, true);
    return field == null
        ? null
        : rewrite(
            List.of(new Use(call, target(field, target) + "." + name, field)), List.of(), call);
  }

  @Nullable Rewrite write(
      MethodInvocation call, Expression target, @Nullable String name, Expression value) {
    ITypeBinding owner = ReflectionRewriter.classOf(target, types);
    IVariableBinding field =
        owner == null || name == null ? null : ReflectionRewriter.field(owner, name, true);
    if (field == null
        || Modifier.isFinal(field.getModifiers())
        || !(call.getParent() instanceof ExpressionStatement)) {
      return null;
    }
    String text = target(field, target) + "." + name + " = " + session.text(value);
    return rewrite(List.of(new Use(call, text, field)), List.of(), call);
  }

  @Nullable Rewrite invoke(
      MethodInvocation call, Expression target, @Nullable String name, List<Expression> args) {
    ITypeBinding owner = ReflectionRewriter.classOf(target, types);
    IMethodBinding method =
        owner == null || name == null
            ? null
            : ReflectionRewriter.methodByCount(owner, name, args.size());
    if (method == null) {
      return null;
    }
    String text = target(method, target) + "." + name + "(" + texts(args) + ")";
    return rewrite(List.of(new Use(call, text, method)), List.of(), call);
  }

  @Nullable Rewrite construct(MethodInvocation call, Expression type, List<Expression> args) {
    ITypeBinding owner = ReflectionRewriter.classOf(type, types);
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

  @Nullable Rewrite rewrite(List<Use> uses, List<Statement> removals, ASTNode anchor) {
    if (uses.stream().anyMatch(use -> leavesBrokenTry(use.node()))) {
      return null;
    }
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
          unwrapTries(anchor, replaced);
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

  /**
   * The {@code try} statements around the anchor and the replaced nodes that only caught reflection
   * exceptions and no longer can are unwrapped, if {@link #canUnwrap} allows it.
   */
  private void unwrapTries(ASTNode anchor, Set<ASTNode> replaced) {
    Set<TryStatement> tries = Collections.newSetFromMap(new IdentityHashMap<>());
    List<ASTNode> starts = new ArrayList<>(replaced);
    starts.add(anchor);
    for (ASTNode start : starts) {
      for (ASTNode current = start; current != null; current = current.getParent()) {
        if (current instanceof TryStatement found) {
          tries.add(found);
          break;
        }
      }
    }
    tries.forEach(tryStatement -> unwrapTry(tryStatement, replaced));
  }

  private void unwrapTry(TryStatement tryStatement, Set<ASTNode> replaced) {
    if (tryStatement.getFinally() != null
        || !tryStatement.resources().isEmpty()
        || !(tryStatement.getParent() instanceof Block parent)
        || !catchesOnlyReflectionExceptions(tryStatement)
        || !canUnwrap(tryStatement)) {
      return;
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

  private static boolean catchesOnlyReflectionExceptions(TryStatement tryStatement) {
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
          return false;
        }
      }
    }
    return true;
  }

  /**
   * Whether unwrapping a {@code try} keeps the code's meaning. Its catch clauses disappear, so each
   * must be trivial ({@link #isTrivial}), and the locals declared in its body move to the enclosing
   * block, so none may share a name with another local declared there.
   */
  private static boolean canUnwrap(TryStatement tryStatement) {
    for (Object item : tryStatement.catchClauses()) {
      if (!isTrivial((CatchClause) item)) {
        return false;
      }
    }
    if (!(tryStatement.getParent() instanceof Block parent)) {
      return true;
    }
    Set<String> hoisted = new HashSet<>();
    for (Object item : tryStatement.getBody().statements()) {
      hoisted.addAll(declaredNames((Statement) item));
    }
    for (Object item : parent.statements()) {
      if (item != tryStatement) {
        for (String name : declaredNames((Statement) item)) {
          if (hoisted.contains(name)) {
            return false;
          }
        }
      }
    }
    return true;
  }

  private static List<String> declaredNames(Statement statement) {
    List<String> names = new ArrayList<>();
    if (statement instanceof VariableDeclarationStatement declaration) {
      for (Object fragment : declaration.fragments()) {
        names.add(((VariableDeclarationFragment) fragment).getName().getIdentifier());
      }
    } else if (statement instanceof TypeDeclarationStatement declaration) {
      names.add(declaration.getDeclaration().getName().getIdentifier());
    }
    return names;
  }

  /**
   * A catch clause that only gives up, without looking at the exception: its body is one {@code
   * throw} of the exception itself or of a new exception, or one call of {@code fail}, and the new
   * exception or the call is given nothing but literals and the caught exception, as is. A clause
   * that reads the exception ({@code e.getCause()}), asserts on it, handles it or swallows it is
   * not trivial: the rewrite could not keep it, as the direct access throws no reflection
   * exception.
   */
  private static boolean isTrivial(CatchClause clause) {
    IVariableBinding caught = clause.getException().resolveBinding();
    List<?> statements = clause.getBody().statements();
    if (caught == null || statements.size() != 1) {
      return false;
    }
    Object statement = statements.get(0);
    if (statement instanceof ThrowStatement thrown) {
      if (thrown.getExpression() instanceof ClassInstanceCreation created) {
        return created.getAnonymousClassDeclaration() == null
            && created.getExpression() == null
            && isOpaque(created.arguments(), caught);
      }
      return isOpaque(thrown.getExpression(), caught);
    }
    return statement instanceof ExpressionStatement expression
        && expression.getExpression() instanceof MethodInvocation call
        && call.getName().getIdentifier().equals("fail")
        && isOpaque(call.arguments(), caught);
  }

  private static boolean isOpaque(List<?> expressions, IVariableBinding caught) {
    return expressions.stream().allMatch(expression -> isOpaque((Expression) expression, caught));
  }

  private static boolean isOpaque(Expression expression, IVariableBinding caught) {
    if (expression instanceof InfixExpression sum) {
      return isOpaque(sum.getLeftOperand(), caught)
          && isOpaque(sum.getRightOperand(), caught)
          && isOpaque(sum.extendedOperands(), caught);
    }
    return expression instanceof StringLiteral
        || expression instanceof NumberLiteral
        || expression instanceof BooleanLiteral
        || expression instanceof CharacterLiteral
        || expression instanceof NullLiteral
        || expression instanceof SimpleName name && caught.isEqualTo(name.resolveBinding());
  }

  /**
   * Whether the rewrite would leave a {@code try} that cannot stay and cannot be unwrapped: its
   * catch clauses name only reflection exceptions, which the direct access no longer throws, so the
   * compiler would reject them, and {@link #canUnwrap} refuses to drop them. Such a rewrite is not
   * offered. It is also not offered when other reflection stays in the same {@code try}, which
   * would have kept it valid: the rewrite is conservative.
   */
  private static boolean leavesBrokenTry(ASTNode use) {
    for (ASTNode current = use; current != null; current = current.getParent()) {
      if (current instanceof TryStatement tryStatement) {
        return tryStatement.getFinally() == null
            && tryStatement.resources().isEmpty()
            && isInBody(tryStatement, use)
            && catchesOnlyReflectionExceptions(tryStatement)
            && !canUnwrap(tryStatement);
      }
    }
    return false;
  }

  private static boolean isInBody(TryStatement tryStatement, ASTNode node) {
    for (ASTNode current = node; current != null; current = current.getParent()) {
      if (current == tryStatement.getBody()) {
        return true;
      }
    }
    return false;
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
    org.eclipse.jdt.core.dom.CompilationUnit unit = session.unit();
    for (Object item : unit.imports()) {
      ImportDeclaration declaration = (ImportDeclaration) item;
      if (declaration.isStatic() || declaration.isOnDemand()) {
        continue;
      }
      String name = declaration.getName().getFullyQualifiedName();
      if (!isReflectionImport(name)) {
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

  private static boolean isReflectionImport(String name) {
    return name.equals(ReflectionRewriter.SPRING)
        || name.equals(ReflectionRewriter.FIELD_UTILS)
        || name.equals(ReflectionRewriter.METHOD_UTILS)
        || name.equals(ReflectionRewriter.CONSTRUCTOR_UTILS)
        || ReflectionRewriter.WHITEBOX.contains(name)
        || ReflectionRewriter.HANDLES.contains(name);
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

  String target(IBinding member, Expression target) {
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

  String spread(IMethodBinding method, List<Expression> args, int from) {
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

  String texts(List<Expression> args) {
    List<String> texts = new ArrayList<>();
    for (Expression arg : args) {
      texts.add(session.text(arg));
    }
    return String.join(", ", texts);
  }

  private static String boxed(String primitive) {
    return switch (primitive) {
      case "int" -> "java.lang.Integer";
      case "char" -> "java.lang.Character";
      default -> "java.lang." + Character.toUpperCase(primitive.charAt(0)) + primitive.substring(1);
    };
  }
}
