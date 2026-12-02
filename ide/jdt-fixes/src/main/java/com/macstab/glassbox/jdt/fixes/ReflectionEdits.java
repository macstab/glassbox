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
import org.eclipse.jdt.core.dom.TryStatement;
import org.eclipse.jdt.core.dom.Type;
import org.eclipse.jdt.core.dom.TypeLiteral;
import org.eclipse.jdt.core.dom.UnionType;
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

  Rewrite rewrite(List<Use> uses, List<Statement> removals, ASTNode anchor) {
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
