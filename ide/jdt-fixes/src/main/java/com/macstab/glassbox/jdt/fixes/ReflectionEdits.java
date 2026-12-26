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
import org.eclipse.jdt.core.dom.AnonymousClassDeclaration;
import org.eclipse.jdt.core.dom.ArrayCreation;
import org.eclipse.jdt.core.dom.Block;
import org.eclipse.jdt.core.dom.BooleanLiteral;
import org.eclipse.jdt.core.dom.CastExpression;
import org.eclipse.jdt.core.dom.CatchClause;
import org.eclipse.jdt.core.dom.CharacterLiteral;
import org.eclipse.jdt.core.dom.ClassInstanceCreation;
import org.eclipse.jdt.core.dom.EnumDeclaration;
import org.eclipse.jdt.core.dom.Expression;
import org.eclipse.jdt.core.dom.ExpressionStatement;
import org.eclipse.jdt.core.dom.IBinding;
import org.eclipse.jdt.core.dom.IMethodBinding;
import org.eclipse.jdt.core.dom.ITypeBinding;
import org.eclipse.jdt.core.dom.IVariableBinding;
import org.eclipse.jdt.core.dom.ImportDeclaration;
import org.eclipse.jdt.core.dom.InfixExpression;
import org.eclipse.jdt.core.dom.LambdaExpression;
import org.eclipse.jdt.core.dom.MethodInvocation;
import org.eclipse.jdt.core.dom.Modifier;
import org.eclipse.jdt.core.dom.NullLiteral;
import org.eclipse.jdt.core.dom.NumberLiteral;
import org.eclipse.jdt.core.dom.ParenthesizedExpression;
import org.eclipse.jdt.core.dom.RecordDeclaration;
import org.eclipse.jdt.core.dom.SimpleName;
import org.eclipse.jdt.core.dom.SingleVariableDeclaration;
import org.eclipse.jdt.core.dom.Statement;
import org.eclipse.jdt.core.dom.StringLiteral;
import org.eclipse.jdt.core.dom.SuperMethodInvocation;
import org.eclipse.jdt.core.dom.ThrowStatement;
import org.eclipse.jdt.core.dom.TryStatement;
import org.eclipse.jdt.core.dom.Type;
import org.eclipse.jdt.core.dom.TypeDeclaration;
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
    List<Expression> passed = passed(args);
    IMethodBinding method =
        owner == null || name == null || passed == null
            ? null
            : ReflectionRewriter.methodByCount(owner, name, passed.size());
    if (method == null || isVoidValue(method, call)) {
      return null;
    }
    String text = target(method, target) + "." + name + "(" + texts(passed) + ")";
    return rewrite(List.of(new Use(call, text, method)), List.of(), call);
  }

  @Nullable Rewrite construct(MethodInvocation call, Expression type, List<Expression> args) {
    ITypeBinding owner = ReflectionRewriter.classOf(type, types);
    IMethodBinding constructor = null;
    List<Expression> passed = passed(args);
    if (owner != null && passed != null) {
      for (IMethodBinding candidate : owner.getDeclaredMethods()) {
        if (candidate.isConstructor() && candidate.getParameterTypes().length == passed.size()) {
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
    String text = "new " + session.typeName(owner) + "(" + texts(passed) + ")";
    return rewrite(List.of(new Use(call, text, constructor)), List.of(), call);
  }

  // ------------------------------------------------------------- the edit

  @Nullable Rewrite rewrite(List<Use> uses, List<Statement> removals, ASTNode anchor) {
    Set<ASTNode> replaced = Collections.newSetFromMap(new IdentityHashMap<>());
    uses.forEach(use -> replaced.add(use.node()));
    replaced.addAll(removals);
    List<TryStatement> tries = deadCatchTries(anchor, replaced);
    if (!canUnwrapAll(tries, replaced)) {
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
          for (Use use : uses) {
            ASTNode node = outer(use.node(), use.target());
            Expression created =
                (Expression)
                    session
                        .rewrite()
                        .createStringPlaceholder(use.text(), ASTNode.METHOD_INVOCATION);
            session.rewrite().replace(node, created, null);
          }
          for (Statement statement : removals) {
            session.rewrite().remove(statement, null);
          }
          tries.forEach(tryStatement -> unwrapTry(tryStatement, replaced));
          dropImports(replaced, tries);
        });
  }

  /**
   * The node to replace: the call, or a cast around it to the very type of the direct access. A
   * boxing cast such as {@code (Integer)} around an {@code int} stays: it decides the overload that
   * is called and whether the value can be dereferenced.
   */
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
          && castType.getErasure().isEqualTo(valueType.getErasure())) {
        return cast;
      }
    }
    return node;
  }

  /**
   * The {@code try} statements whose catch clauses name a reflection exception that nothing in the
   * body throws any more once the replaced nodes are gone: every enclosing {@code try} of the
   * anchor and the replaced nodes that has such a catch clause and no other reflection left in its
   * body.
   */
  private static List<TryStatement> deadCatchTries(ASTNode anchor, Set<ASTNode> replaced) {
    List<TryStatement> tries = new ArrayList<>();
    List<ASTNode> starts = new ArrayList<>(replaced);
    starts.add(anchor);
    for (ASTNode start : starts) {
      ASTNode child = start;
      for (ASTNode current = start.getParent(); current != null; current = current.getParent()) {
        if (current instanceof TryStatement tryStatement
            && child == tryStatement.getBody()
            && catchesReflectionException(tryStatement)
            && hasDeadCatch(tryStatement, replaced)
            && tries.stream().noneMatch(known -> known == tryStatement)) {
          tries.add(tryStatement);
        }
        child = current;
      }
    }
    return tries;
  }

  /**
   * Whether every such {@code try} can go, and none is inside another, which would be unwrapped.
   */
  private static boolean canUnwrapAll(List<TryStatement> tries, Set<ASTNode> replaced) {
    for (TryStatement tryStatement : tries) {
      if (!canUnwrap(tryStatement, replaced)) {
        return false;
      }
      for (TryStatement other : tries) {
        if (other != tryStatement && isInside(other, tryStatement)) {
          return false;
        }
      }
    }
    return true;
  }

  private static boolean isInside(ASTNode node, ASTNode ancestor) {
    for (ASTNode current = node.getParent(); current != null; current = current.getParent()) {
      if (current == ancestor) {
        return true;
      }
    }
    return false;
  }

  private void unwrapTry(TryStatement tryStatement, Set<ASTNode> replaced) {
    Block parent = (Block) tryStatement.getParent();
    ListRewrite statements = session.rewrite().getListRewrite(parent, Block.STATEMENTS_PROPERTY);
    for (Object item : tryStatement.getBody().statements()) {
      Statement statement = (Statement) item;
      if (!replaced.contains(statement)) {
        statements.insertBefore(session.rewrite().createMoveTarget(statement), tryStatement, null);
      }
    }
    statements.remove(tryStatement, null);
  }

  private static boolean catchesReflectionException(TryStatement tryStatement) {
    return reflectionCatches(tryStatement, true);
  }

  private static boolean catchesOnlyReflectionExceptions(TryStatement tryStatement) {
    return reflectionCatches(tryStatement, false);
  }

  /**
   * Whether any (or, if not {@code any}, every) caught type of a {@code try} is a reflection one.
   */
  private static boolean reflectionCatches(TryStatement tryStatement, boolean any) {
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
        // The null case is not reached today: even `catch (Missing e)` has a recovered binding;
        // kept
        // so an IDE change counts the type as not reflective instead of throwing.
        boolean reflective =
            binding != null && REFLECTIVE_EXCEPTIONS.contains(binding.getQualifiedName());
        if (reflective == any) {
          return any;
        }
      }
    }
    return !any;
  }

  /**
   * Whether unwrapping a {@code try} keeps the code's meaning and compiles. It needs a block as its
   * parent and neither a {@code finally} nor resources. Its catch clauses disappear, so each must
   * name only reflection exceptions and be trivial ({@link #isTrivial}). The locals declared in its
   * body move to the enclosing block, so none may share a name with any other declaration in that
   * block, however deeply nested, the ones of other tries included. What the rewrite removes
   * ({@code replaced}) does not count.
   */
  private static boolean canUnwrap(TryStatement tryStatement, Set<ASTNode> replaced) {
    if (stillThrowsCaught(tryStatement, replaced)
        || tryStatement.getFinally() != null
        || !tryStatement.resources().isEmpty()
        || !(tryStatement.getParent() instanceof Block parent)
        || !catchesOnlyReflectionExceptions(tryStatement)) {
      return false;
    }
    for (Object item : tryStatement.catchClauses()) {
      if (!isTrivial((CatchClause) item)) {
        return false;
      }
    }
    Set<String> hoisted = new HashSet<>();
    for (Object item : tryStatement.getBody().statements()) {
      if (!replaced.contains(item)) {
        hoisted.addAll(declaredNames((Statement) item));
      }
    }
    if (hoisted.isEmpty()) {
      return true;
    }
    boolean[] clash = {false};
    parent.accept(
        new ASTVisitor() {
          @Override
          public boolean preVisit2(ASTNode node) {
            return node != tryStatement && !replaced.contains(node);
          }

          @Override
          public boolean visit(VariableDeclarationFragment fragment) {
            return declare(fragment.getName());
          }

          @Override
          public boolean visit(SingleVariableDeclaration declaration) {
            return declare(declaration.getName());
          }

          @Override
          public boolean visit(TypeDeclaration declaration) {
            return declare(declaration.getName());
          }

          @Override
          public boolean visit(EnumDeclaration declaration) {
            return declare(declaration.getName());
          }

          @Override
          public boolean visit(RecordDeclaration declaration) {
            return declare(declaration.getName());
          }

          private boolean declare(SimpleName name) {
            clash[0] |= hoisted.contains(name.getIdentifier());
            return true;
          }
        });
    return !clash[0];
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
    // The null case is not reached today: the catch variable always has a binding; kept so an IDE
    // change makes the clause not trivial instead of throwing.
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
   * Whether something that stays in the body of a {@code try} still throws one of its reflection
   * exceptions, or a supertype or subtype of it, that nothing inside the body catches first: then
   * the catch clause is still needed.
   */
  private static boolean stillThrowsCaught(TryStatement tryStatement, Set<ASTNode> replaced) {
    List<ITypeBinding> escaping = escaping(tryStatement, replaced);
    return reflectiveCatches(tryStatement).stream()
        .anyMatch(caught -> escaping.stream().anyMatch(thrown -> related(caught, thrown)));
  }

  /**
   * Whether a reflection exception of a catch clause, one alternative of a multi-catch included, is
   * thrown by nothing that stays in the body: the compiler rejects it, so the {@code try} cannot be
   * kept as it is.
   */
  private static boolean hasDeadCatch(TryStatement tryStatement, Set<ASTNode> replaced) {
    List<ITypeBinding> escaping = escaping(tryStatement, replaced);
    return reflectiveCatches(tryStatement).stream()
        .anyMatch(caught -> escaping.stream().noneMatch(thrown -> related(caught, thrown)));
  }

  private static List<ITypeBinding> reflectiveCatches(TryStatement tryStatement) {
    List<ITypeBinding> caught = new ArrayList<>();
    for (Object item : tryStatement.catchClauses()) {
      for (ITypeBinding type : caughtTypes((CatchClause) item)) {
        if (REFLECTIVE_EXCEPTIONS.contains(type.getQualifiedName())) {
          caught.add(type);
        }
      }
    }
    return caught;
  }

  /**
   * What the code that stays in the body of a {@code try} throws out of it. The arguments of a
   * replaced call stay in the code. The body of a lambda, an anonymous class or a local class
   * throws when it runs, not out of the {@code try}.
   */
  private static List<ITypeBinding> escaping(TryStatement tryStatement, Set<ASTNode> replaced) {
    List<ITypeBinding> escaping = new ArrayList<>();
    tryStatement
        .getBody()
        .accept(
            new ASTVisitor() {
              @Override
              public boolean preVisit2(ASTNode node) {
                if (node instanceof LambdaExpression
                    || node instanceof AnonymousClassDeclaration
                    || node instanceof TypeDeclarationStatement) {
                  return false;
                }
                if (replaced.contains(node)) {
                  // the call goes, its arguments stay in the direct access
                  if (node instanceof MethodInvocation call) {
                    for (Object argument : call.arguments()) {
                      ((ASTNode) argument).accept(this);
                    }
                  }
                  return false;
                }
                for (ITypeBinding thrown : thrownBy(node)) {
                  if (!caughtBetween(node, tryStatement.getBody(), thrown)) {
                    escaping.add(thrown);
                  }
                }
                return true;
              }
            });
    return escaping;
  }

  /** The exceptions a call, a creation or a {@code throw} declares or throws. */
  private static List<ITypeBinding> thrownBy(ASTNode node) {
    IMethodBinding method =
        node instanceof MethodInvocation call
            ? call.resolveMethodBinding()
            : node instanceof SuperMethodInvocation call
                ? call.resolveMethodBinding()
                : node instanceof ClassInstanceCreation creation
                    ? creation.resolveConstructorBinding()
                    : null;
    if (method != null) {
      return List.of(method.getExceptionTypes());
    }
    if (node instanceof ThrowStatement thrown
        && thrown.getExpression().resolveTypeBinding() != null) {
      return List.of(thrown.getExpression().resolveTypeBinding());
    }
    return List.of();
  }

  /** Whether a {@code try} between the node and the body catches the exception. */
  private static boolean caughtBetween(ASTNode node, Block body, ITypeBinding thrown) {
    ASTNode child = node;
    for (ASTNode current = node.getParent(); current != body; current = current.getParent()) {
      if (current instanceof TryStatement inner && child == inner.getBody()) {
        for (Object item : inner.catchClauses()) {
          for (ITypeBinding type : caughtTypes((CatchClause) item)) {
            if (thrown.isSubTypeCompatible(type)) {
              return true;
            }
          }
        }
      }
      child = current;
    }
    return false;
  }

  private static List<ITypeBinding> caughtTypes(CatchClause clause) {
    Type type = clause.getException().getType();
    List<Type> alternatives = new ArrayList<>();
    if (type instanceof UnionType union) {
      for (Object alternative : union.types()) {
        alternatives.add((Type) alternative);
      }
    } else {
      alternatives.add(type);
    }
    List<ITypeBinding> result = new ArrayList<>();
    for (Type alternative : alternatives) {
      // The null case is not reached today: a catch type always resolves, even a missing one; kept
      // so an IDE change skips it instead of throwing.
      if (alternative.resolveBinding() != null) {
        result.add(alternative.resolveBinding());
      }
    }
    return result;
  }

  /** A type variable counts as its bound: it may be any exception the bound allows. */
  private static boolean related(ITypeBinding caught, ITypeBinding thrown) {
    ITypeBinding bound = thrown.getErasure();
    return bound.isSubTypeCompatible(caught) || caught.isSubTypeCompatible(bound);
  }

  /**
   * Imports of the reflection utilities and exceptions that no remaining code uses are dropped:
   * neither the replaced nodes nor the catch clauses of the unwrapped tries remain.
   */
  private void dropImports(Set<ASTNode> replaced, List<TryStatement> unwrapped) {
    Set<ASTNode> removed = new HashSet<>(replaced);
    for (TryStatement tryStatement : unwrapped) {
      for (Object catchClause : tryStatement.catchClauses()) {
        removed.add((ASTNode) catchClause);
      }
    }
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
              return !removed.contains(node) && !(node instanceof ImportDeclaration);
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
        || ReflectionRewriter.HANDLES.contains(name)
        || REFLECTIVE_EXCEPTIONS.contains(name);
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

  /** Whether the call's result is used although the method returns none. */
  static boolean isVoidValue(IMethodBinding method, MethodInvocation call) {
    return method.getReturnType().getName().equals("void")
        && !(call.getParent() instanceof ExpressionStatement);
  }

  /** The arguments of a varargs call, spread; {@code null} if they cannot be told. */
  @Nullable String spread(List<Expression> args, int from) {
    List<Expression> passed = passed(args.subList(Math.min(from, args.size()), args.size()));
    return passed == null ? null : texts(passed);
  }

  /**
   * The values a reflective varargs call ({@code Object...}) passes on. A single reference array is
   * the whole argument list, not one value: its elements if it is written out, {@code null} if it
   * is a variable or a call, whose length is not known here.
   */
  @Nullable List<Expression> passed(List<Expression> args) {
    if (args.size() != 1) {
      return args;
    }
    ITypeBinding type = args.get(0).resolveTypeBinding();
    if (type == null || !type.isArray() || type.getComponentType().isPrimitive()) {
      return args;
    }
    if (!(args.get(0) instanceof ArrayCreation creation) || creation.getInitializer() == null) {
      return null;
    }
    List<Expression> items = new ArrayList<>();
    for (Object item : creation.getInitializer().expressions()) {
      items.add((Expression) item);
    }
    return items;
  }

  String texts(List<Expression> args) {
    List<String> texts = new ArrayList<>();
    for (Expression arg : args) {
      texts.add(session.text(arg));
    }
    return String.join(", ", texts);
  }
}
