/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.jdt.fixes;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import org.eclipse.jdt.core.dom.ASTNode;
import org.eclipse.jdt.core.dom.ASTVisitor;
import org.eclipse.jdt.core.dom.CompilationUnit;
import org.eclipse.jdt.core.dom.Expression;
import org.eclipse.jdt.core.dom.ExpressionStatement;
import org.eclipse.jdt.core.dom.IBinding;
import org.eclipse.jdt.core.dom.IMethodBinding;
import org.eclipse.jdt.core.dom.ITypeBinding;
import org.eclipse.jdt.core.dom.IVariableBinding;
import org.eclipse.jdt.core.dom.MethodInvocation;
import org.eclipse.jdt.core.dom.Modifier;
import org.eclipse.jdt.core.dom.ParenthesizedExpression;
import org.eclipse.jdt.core.dom.SimpleName;
import org.eclipse.jdt.core.dom.Statement;
import org.eclipse.jdt.core.dom.StringLiteral;
import org.eclipse.jdt.core.dom.TypeLiteral;
import org.eclipse.jdt.core.dom.VariableDeclarationFragment;
import org.eclipse.jdt.core.dom.VariableDeclarationStatement;
import org.jspecify.annotations.Nullable;

/**
 * Recognizes reflective access to private members on the Eclipse DOM, the same shapes as the
 * IntelliJ plugin: Spring's {@code ReflectionTestUtils}, the {@code FieldUtils}, {@code
 * MethodUtils} and {@code ConstructorUtils} of commons-lang3, the {@code Whitebox} of Mockito and
 * PowerMock, and the JDK pattern ({@code getDeclaredField}, {@code getDeclaredMethod}, {@code
 * getDeclaredConstructor}, {@code Class.forName} with {@code setAccessible(true)}) for fields,
 * methods, constructors, private nested classes and enums. Turning a recognized use into the {@link
 * Rewrite} that replaces it is {@link ReflectionEdits}.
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

  static final String SPRING = "org.springframework.test.util.ReflectionTestUtils";
  static final String FIELD_UTILS = "org.apache.commons.lang3.reflect.FieldUtils";
  static final String METHOD_UTILS = "org.apache.commons.lang3.reflect.MethodUtils";
  static final String CONSTRUCTOR_UTILS = "org.apache.commons.lang3.reflect.ConstructorUtils";
  static final Set<String> WHITEBOX =
      Set.of("org.mockito.internal.util.reflection.Whitebox", "org.powermock.reflect.Whitebox");

  /** The accessors of {@code java.lang.reflect.Field} that read the field. */
  private static final Set<String> FIELD_READS =
      Set.of(
          "get",
          "getBoolean",
          "getByte",
          "getChar",
          "getShort",
          "getInt",
          "getLong",
          "getFloat",
          "getDouble");

  /** The accessors of {@code java.lang.reflect.Field} that write the field. */
  private static final Set<String> FIELD_WRITES =
      Set.of(
          "set",
          "setBoolean",
          "setByte",
          "setChar",
          "setShort",
          "setInt",
          "setLong",
          "setFloat",
          "setDouble");

  static final Set<String> HANDLES =
      Set.of(
          "java.lang.reflect.Field",
          "java.lang.reflect.Method",
          "java.lang.reflect.Constructor",
          "java.lang.reflect.AccessibleObject",
          "java.lang.reflect.Executable",
          "java.lang.Class");

  private final Session session;
  private final Types types;
  private final ReflectionEdits edits;

  /**
   * Creates a rewriter for one unit.
   *
   * @param session the changes of the test unit
   * @param types finds types by name
   */
  public ReflectionRewriter(Session session, Types types) {
    this.session = session;
    this.types = types;
    this.edits = new ReflectionEdits(session, types);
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
    if (!HANDLES.contains(owner) && takesParameterTypes(method)) {
      return null; // the arguments come as an array next to their types, not as the call's own
    }
    if (owner.equals(SPRING)) {
      return switch (name) {
        case "setField" ->
            args.size() >= 3
                ? edits.write(call, args.get(0), string(args.get(1)), args.get(2))
                : null;
        case "getField" ->
            args.size() == 2 ? edits.read(call, args.get(0), string(args.get(1))) : null;
        case "invokeMethod" ->
            args.size() >= 2
                ? edits.invoke(call, args.get(0), string(args.get(1)), args.subList(2, args.size()))
                : null;
        default -> null;
      };
    }
    if (owner.equals(FIELD_UTILS)) {
      return switch (name) {
        case "readField", "readDeclaredField", "readStaticField", "readDeclaredStaticField" ->
            args.size() >= 2 ? edits.read(call, args.get(0), string(args.get(1))) : null;
        case "writeField", "writeDeclaredField", "writeStaticField", "writeDeclaredStaticField" ->
            args.size() >= 3
                ? edits.write(call, args.get(0), string(args.get(1)), args.get(2))
                : null;
        default -> null;
      };
    }
    if (owner.equals(METHOD_UTILS) && name.startsWith("invoke")) {
      int nameIndex = args.size() > 2 && isBoolean(args.get(1)) ? 2 : 1;
      return args.size() > nameIndex
          ? edits.invoke(
              call,
              args.get(0),
              string(args.get(nameIndex)),
              args.subList(nameIndex + 1, args.size()))
          : null;
    }
    if (owner.equals(CONSTRUCTOR_UTILS) && name.equals("invokeConstructor") && !args.isEmpty()) {
      return edits.construct(call, args.get(0), args.subList(1, args.size()));
    }
    if (WHITEBOX.contains(owner)) {
      return switch (name) {
        case "setInternalState" ->
            args.size() == 3
                ? edits.write(call, args.get(0), string(args.get(1)), args.get(2))
                : null;
        case "getInternalState" ->
            args.size() == 2 ? edits.read(call, args.get(0), string(args.get(1))) : null;
        case "invokeMethod" ->
            args.size() >= 2 && string(args.get(1)) != null
                ? edits.invoke(call, args.get(0), string(args.get(1)), args.subList(2, args.size()))
                : null;
        case "invokeConstructor" ->
            !args.isEmpty()
                ? edits.construct(call, args.get(0), args.subList(1, args.size()))
                : null;
        default -> null;
      };
    }
    return HANDLES.contains(owner) ? jdk(call) : null;
  }

  private static boolean takesParameterTypes(IMethodBinding method) {
    for (ITypeBinding parameter : method.getParameterTypes()) {
      if (parameter.isArray()
          && parameter.getElementType().getErasure().getQualifiedName().equals("java.lang.Class")) {
        return true;
      }
    }
    return false;
  }

  // ------------------------------------------------------------------ JDK

  /** A member found by name through the JDK reflection API. */
  record Found(IBinding member, ITypeBinding owner) {}

  /** One use of a reflective handle and the plain Java that replaces it. */
  record Use(Expression node, String text, IBinding target) {}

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
    return use == null ? null : edits.rewrite(List.of(use), List.of(), call);
  }

  private @Nullable Found lookup(MethodInvocation lookup) {
    String name = lookup.getName().getIdentifier();
    List<Expression> args = arguments(lookup);
    if (name.equals("forName") && !args.isEmpty()) {
      String binary = string(args.get(0));
      ITypeBinding type = binary == null ? null : types.find(binary);
      return type == null ? null : new Found(type, type);
    }
    ITypeBinding owner = classOf(lookup.getExpression(), types);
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
    return edits.rewrite(uses, all, variable);
  }

  /** Whether a call resolves, where it can be resolved, to a method of {@code Field}. */
  private static boolean isFieldAccessor(MethodInvocation use) {
    IMethodBinding method = use.resolveMethodBinding();
    return method == null
        || method
            .getDeclaringClass()
            .getErasure()
            .getQualifiedName()
            .equals("java.lang.reflect.Field");
  }

  private @Nullable Use useOf(MethodInvocation use, Found found) {
    String name = use.getName().getIdentifier();
    List<Expression> args = arguments(use);
    IBinding member = found.member();
    if (member instanceof IVariableBinding field) {
      if (!isFieldAccessor(use)) {
        return null;
      }
      if (FIELD_WRITES.contains(name) && Modifier.isFinal(field.getModifiers())) {
        return null;
      }
      if (FIELD_READS.contains(name) && args.size() == 1) {
        return new Use(use, edits.target(field, args.get(0)) + "." + field.getName(), field);
      }
      if (FIELD_WRITES.contains(name)
          && args.size() == 2
          && use.getParent() instanceof ExpressionStatement) {
        return new Use(
            use,
            edits.target(field, args.get(0))
                + "."
                + field.getName()
                + " = "
                + session.text(args.get(1)),
            field);
      }
      return null;
    }
    if (member instanceof IMethodBinding method && method.isConstructor()) {
      String values = edits.spread(args, 0);
      return name.equals("newInstance") && values != null
          ? new Use(use, "new " + session.typeName(found.owner()) + "(" + values + ")", method)
          : null;
    }
    if (member instanceof IMethodBinding method) {
      String values = edits.spread(args, 1);
      return name.equals("invoke")
              && !args.isEmpty()
              && values != null
              && !ReflectionEdits.isVoidValue(method, use)
          ? new Use(
              use,
              edits.target(method, args.get(0)) + "." + method.getName() + "(" + values + ")",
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
        String values = edits.spread(arguments(creation), 0);
        if (constructor != null && values != null) {
          return new Use(
              creation, "new " + session.typeName(type) + "(" + values + ")", constructor);
        }
      }
    }
    return null;
  }

  // ------------------------------------------------------------- helpers

  static @Nullable ITypeBinding classOf(@Nullable Expression expression, Types types) {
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

  static @Nullable IVariableBinding field(ITypeBinding owner, String name, boolean inherited) {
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

  static @Nullable IMethodBinding methodByCount(ITypeBinding owner, String name, int count) {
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
}
