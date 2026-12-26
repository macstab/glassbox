/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.intellij;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Supplier;

import org.jetbrains.annotations.Nullable;

import com.intellij.codeInsight.ExceptionUtil;
import com.intellij.psi.JavaPsiFacade;
import com.intellij.psi.PsiAnonymousClass;
import com.intellij.psi.PsiArrayType;
import com.intellij.psi.PsiBlockStatement;
import com.intellij.psi.PsiCatchSection;
import com.intellij.psi.PsiClass;
import com.intellij.psi.PsiClassObjectAccessExpression;
import com.intellij.psi.PsiClassType;
import com.intellij.psi.PsiCodeBlock;
import com.intellij.psi.PsiDeclarationStatement;
import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiElementFactory;
import com.intellij.psi.PsiExpression;
import com.intellij.psi.PsiExpressionList;
import com.intellij.psi.PsiExpressionStatement;
import com.intellij.psi.PsiField;
import com.intellij.psi.PsiLambdaExpression;
import com.intellij.psi.PsiLiteralExpression;
import com.intellij.psi.PsiLocalVariable;
import com.intellij.psi.PsiMember;
import com.intellij.psi.PsiMethod;
import com.intellij.psi.PsiMethodCallExpression;
import com.intellij.psi.PsiModifier;
import com.intellij.psi.PsiNamedElement;
import com.intellij.psi.PsiNewExpression;
import com.intellij.psi.PsiParameter;
import com.intellij.psi.PsiParenthesizedExpression;
import com.intellij.psi.PsiPolyadicExpression;
import com.intellij.psi.PsiPrimitiveType;
import com.intellij.psi.PsiReferenceExpression;
import com.intellij.psi.PsiStatement;
import com.intellij.psi.PsiSubstitutor;
import com.intellij.psi.PsiThrowStatement;
import com.intellij.psi.PsiTryStatement;
import com.intellij.psi.PsiType;
import com.intellij.psi.PsiTypeCastExpression;
import com.intellij.psi.PsiTypeElement;
import com.intellij.psi.PsiVariable;
import com.intellij.psi.search.GlobalSearchScope;
import com.intellij.psi.search.searches.ReferencesSearch;
import com.intellij.psi.util.PsiTreeUtil;
import com.intellij.psi.util.PsiUtil;
import com.intellij.psi.util.TypeConversionUtil;
import com.macstab.glassbox.rules.AccessKind;

/**
 * Turns reflective access to private members into plain Java, the access GlassBox makes possible,
 * and opens the target ({@link Openers}).
 *
 * <p>Two shapes are recognized:
 *
 * <ul>
 *   <li><b>One call</b> of a reflection utility: Spring's {@code ReflectionTestUtils}, the {@code
 *       FieldUtils}, {@code MethodUtils} and {@code ConstructorUtils} of commons-lang3, the {@code
 *       Whitebox} of Mockito and PowerMock.
 *   <li><b>The JDK pattern</b>: a local variable holding a {@code Field}, {@code Method}, {@code
 *       Constructor} or {@code Class} found by name ({@code getDeclaredField}, {@code
 *       getDeclaredMethod}, {@code getDeclaredConstructor}, {@code Class.forName}), made accessible
 *       ({@code setAccessible(true)}, {@code trySetAccessible()}) and used ({@code get}, {@code
 *       getInt}, …, {@code set}, {@code setInt}, …, {@code invoke}, {@code newInstance}, {@code
 *       getEnumConstants}). All uses are replaced, then the variable and the accessibility calls
 *       are removed.
 * </ul>
 *
 * <p>Casts that the direct access makes redundant are removed, and a {@code try} statement that
 * only caught the reflection exceptions is unwrapped.
 */
final class ReflectionRewriter {

  /**
   * A recognized reflective access, ready to be replaced.
   *
   * @param targets what the direct access needs opened: the member, and its class if a test cannot
   *     name it
   * @param kinds how the new code accesses the first target: a field set is a {@code WRITE}, not
   *     the {@code READ} the reflective call itself resembles
   * @param anchor where the access is
   * @param apply replaces the access and returns the new code; runs in a write action
   */
  record Rewrite(
      List<PsiMember> targets,
      Set<AccessKind> kinds,
      PsiElement anchor,
      Supplier<List<PsiElement>> apply) {

    Rewrite(
        PsiMember target,
        Set<AccessKind> kinds,
        PsiElement anchor,
        Supplier<List<PsiElement>> apply) {
      this(withClass(target), kinds, anchor, apply);
    }

    private static List<PsiMember> withClass(PsiMember target) {
      List<PsiMember> targets = new ArrayList<>();
      targets.add(target);
      PsiClass owner =
          target instanceof PsiClass type ? type.getContainingClass() : target.getContainingClass();
      for (PsiClass current = target instanceof PsiClass type ? type : owner;
          current != null;
          current = current.getContainingClass()) {
        if (current != target && !current.hasModifierProperty(PsiModifier.PUBLIC)) {
          targets.add(current);
        }
      }
      return targets;
    }
  }

  private static final String SPRING = "org.springframework.test.util.ReflectionTestUtils";
  private static final String FIELD_UTILS = "org.apache.commons.lang3.reflect.FieldUtils";
  private static final String METHOD_UTILS = "org.apache.commons.lang3.reflect.MethodUtils";
  private static final String CONSTRUCTOR_UTILS =
      "org.apache.commons.lang3.reflect.ConstructorUtils";
  private static final Set<String> WHITEBOX =
      Set.of("org.mockito.internal.util.reflection.Whitebox", "org.powermock.reflect.Whitebox");

  private static final Set<String> REFLECTIVE_EXCEPTIONS =
      Set.of(
          "java.lang.ReflectiveOperationException",
          "java.lang.NoSuchFieldException",
          "java.lang.NoSuchMethodException",
          "java.lang.IllegalAccessException",
          "java.lang.InstantiationException",
          "java.lang.ClassNotFoundException",
          "java.lang.reflect.InvocationTargetException");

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

  private ReflectionRewriter() {}

  /** The rewrite of the reflective access at {@code call}, if it is one this class understands. */
  static @Nullable Rewrite find(PsiMethodCallExpression call) {
    PsiMethod method = call.resolveMethod();
    PsiClass owner = method == null ? null : method.getContainingClass();
    String ownerName = owner == null ? null : owner.getQualifiedName();
    if (ownerName == null) {
      return null;
    }
    if (!isReflectionOwner(ownerName) && takesParameterTypes(method)) {
      return null; // the arguments come as an array next to their types, not as the call's own
    }
    if (ownerName.equals(SPRING)) {
      return spring(call, method.getName());
    }
    if (ownerName.equals(FIELD_UTILS)) {
      return fieldUtils(call, method.getName());
    }
    if (ownerName.equals(METHOD_UTILS)) {
      return methodUtils(call, method.getName());
    }
    if (ownerName.equals(CONSTRUCTOR_UTILS) && method.getName().equals("invokeConstructor")) {
      return construct(call, argument(call, 0), arguments(call, 1));
    }
    if (WHITEBOX.contains(ownerName)) {
      return whitebox(call, method.getName());
    }
    return jdk(call, method, ownerName);
  }

  // ------------------------------------------------------------- one call

  private static @Nullable Rewrite spring(PsiMethodCallExpression call, String name) {
    PsiExpression[] args = call.getArgumentList().getExpressions();
    return switch (name) {
      case "setField" -> args.length >= 3 ? write(call, args[0], string(args[1]), args[2]) : null;
      case "getField" -> args.length == 2 ? read(call, args[0], string(args[1])) : null;
      case "invokeMethod" ->
          args.length >= 2 ? invoke(call, args[0], string(args[1]), arguments(call, 2)) : null;
      default -> null;
    };
  }

  private static @Nullable Rewrite fieldUtils(PsiMethodCallExpression call, String name) {
    PsiExpression[] args = call.getArgumentList().getExpressions();
    return switch (name) {
      case "readField", "readDeclaredField", "readStaticField", "readDeclaredStaticField" ->
          args.length >= 2 ? read(call, args[0], string(args[1])) : null;
      case "writeField", "writeDeclaredField", "writeStaticField", "writeDeclaredStaticField" ->
          args.length >= 3 ? write(call, args[0], string(args[1]), args[2]) : null;
      default -> null;
    };
  }

  private static @Nullable Rewrite methodUtils(PsiMethodCallExpression call, String name) {
    PsiExpression[] args = call.getArgumentList().getExpressions();
    if (!name.equals("invokeMethod")
        && !name.equals("invokeExactMethod")
        && !name.equals("invokeStaticMethod")
        && !name.equals("invokeExactStaticMethod")) {
      return null;
    }
    // invokeMethod(object, forceAccess, name, args...) or invokeMethod(object, name, args...)
    int nameIndex = args.length > 2 && PsiTypes.isBoolean(args[1].getType()) ? 2 : 1;
    return args.length > nameIndex
        ? invoke(call, args[0], string(args[nameIndex]), arguments(call, nameIndex + 1))
        : null;
  }

  private static @Nullable Rewrite whitebox(PsiMethodCallExpression call, String name) {
    PsiExpression[] args = call.getArgumentList().getExpressions();
    return switch (name) {
      case "setInternalState" ->
          args.length == 3 ? write(call, args[0], string(args[1]), args[2]) : null;
      case "getInternalState" -> args.length == 2 ? read(call, args[0], string(args[1])) : null;
      case "invokeMethod" ->
          args.length >= 2 && string(args[1]) != null
              ? invoke(call, args[0], string(args[1]), arguments(call, 2))
              : null;
      case "invokeConstructor" ->
          args.length >= 1 ? construct(call, args[0], arguments(call, 1)) : null;
      default -> null;
    };
  }

  private static boolean takesParameterTypes(PsiMethod method) {
    for (PsiParameter parameter : method.getParameterList().getParameters()) {
      if (parameter.getType() instanceof PsiArrayType array
          && "java.lang.Class"
              .equals(TypeConversionUtil.erasure(array.getComponentType()).getCanonicalText())) {
        return true;
      }
    }
    return false;
  }

  // -------------------------------------------------------------- JDK

  private static @Nullable Rewrite jdk(
      PsiMethodCallExpression call, PsiMethod method, String owner) {
    PsiLocalVariable variable = null;
    PsiMethodCallExpression lookup = null;
    PsiExpression qualifier = call.getMethodExpression().getQualifierExpression();
    if (call.getParent() instanceof PsiLocalVariable local && local.getInitializer() == call) {
      // The cursor is on the lookup itself: Field f = X.class.getDeclaredField("name");
      variable = local;
      lookup = call;
    } else if (qualifier instanceof PsiReferenceExpression reference
        && reference.resolve() instanceof PsiLocalVariable local
        && local.getInitializer() instanceof PsiMethodCallExpression init) {
      variable = local;
      lookup = init;
    } else if (qualifier instanceof PsiMethodCallExpression chained) {
      lookup = chained;
    }
    if (lookup == null || !isReflectionOwner(owner)) {
      return null;
    }
    Found found = lookup(lookup);
    if (found == null) {
      return null;
    }
    if (variable != null) {
      return replaceAllUses(variable, found);
    }
    Use use = useOf(call, found);
    return use == null
            || leavesBrokenTry(List.of(call))
            || throwsUnhandled(use.target(), use.node(), List.of(call))
        ? null
        : new Rewrite(
            found.member(),
            EnumSet.of(use.kind()),
            call,
            () -> done(replace(use.node(), use.text())));
  }

  /**
   * Whether a type holds a looked-up member: the JDK handles, not {@code Class}, which looks one
   * up.
   */
  static boolean isHandle(String owner) {
    return !owner.equals("java.lang.Class") && isReflectionOwner(owner);
  }

  private static boolean isReflectionOwner(String owner) {
    return owner.equals("java.lang.reflect.Field")
        || owner.equals("java.lang.reflect.Method")
        || owner.equals("java.lang.reflect.Constructor")
        || owner.equals("java.lang.reflect.AccessibleObject")
        || owner.equals("java.lang.reflect.Executable")
        || owner.equals("java.lang.Class");
  }

  /** A member found by name through the JDK reflection API. */
  private record Found(PsiMember member, PsiClass owner) {}

  private static @Nullable Found lookup(PsiMethodCallExpression lookup) {
    String name = lookup.getMethodExpression().getReferenceName();
    PsiExpression qualifier = lookup.getMethodExpression().getQualifierExpression();
    PsiExpression[] args = lookup.getArgumentList().getExpressions();
    if (name == null) {
      return null;
    }
    if (name.equals("forName") && args.length >= 1) {
      PsiClass type = classByName(lookup, string(args[0]));
      return type == null ? null : new Found(type, type);
    }
    PsiClass owner = classOf(qualifier);
    if (owner == null) {
      return null;
    }
    return switch (name) {
      case "getDeclaredField", "getField" -> {
        PsiField field =
            args.length == 1 && string(args[0]) != null
                ? owner.findFieldByName(string(args[0]), !name.startsWith("getDeclared"))
                : null;
        yield field == null ? null : new Found(field, owner);
      }
      case "getDeclaredMethod", "getMethod" -> {
        PsiMethod found =
            args.length >= 1 ? methodByTypes(owner, string(args[0]), classes(args, 1)) : null;
        yield found == null ? null : new Found(found, owner);
      }
      case "getDeclaredConstructor", "getConstructor" -> {
        PsiMethod found = constructorByTypes(owner, classes(args, 0));
        yield found == null ? null : new Found(found, owner);
      }
      default -> null;
    };
  }

  /** One use of a reflective handle and the plain Java that replaces it. */
  private record Use(PsiExpression node, String text, PsiMember target, AccessKind kind) {}

  /** Replaces every use of a variable holding a reflective handle, then removes it. */
  private static @Nullable Rewrite replaceAllUses(PsiLocalVariable variable, Found found) {
    List<Use> uses = new ArrayList<>();
    List<PsiStatement> removals = new ArrayList<>();
    for (var reference : ReferencesSearch.search(variable, variable.getUseScope()).findAll()) {
      PsiElement element = reference.getElement();
      if (!(element.getParent() instanceof PsiReferenceExpression select)
          || !(select.getParent() instanceof PsiMethodCallExpression call)) {
        return null;
      }
      String name = select.getReferenceName();
      if ("setAccessible".equals(name) || "trySetAccessible".equals(name)) {
        PsiStatement statement = PsiTreeUtil.getParentOfType(call, PsiStatement.class);
        if (!(statement instanceof PsiExpressionStatement)) {
          return null;
        }
        removals.add(statement);
        continue;
      }
      Use use = useOf(call, found);
      if (use == null) {
        return null;
      }
      uses.add(use);
    }
    if (uses.isEmpty()) {
      return null;
    }
    List<PsiElement> replaced = new ArrayList<>(removals);
    uses.forEach(use -> replaced.add(use.node()));
    replaced.add(
        variable.getParent() instanceof PsiDeclarationStatement statement
                && statement.getDeclaredElements().length == 1
            ? statement
            : variable);
    if (leavesBrokenTry(replaced)
        || uses.stream().anyMatch(use -> throwsUnhandled(use.target(), use.node(), replaced))) {
      return null;
    }
    return new Rewrite(
        uses.get(0).target(),
        EnumSet.copyOf(uses.stream().map(Use::kind).toList()),
        variable,
        () -> {
          List<PsiElement> touched = new ArrayList<>();
          for (Use use : uses) {
            touched.add(replace(use.node(), use.text()));
          }
          removals.forEach(PsiElement::delete);
          if (variable.getParent() instanceof PsiDeclarationStatement statement
              && statement.getDeclaredElements().length == 1) {
            statement.delete();
          } else {
            variable.delete();
          }
          return touched;
        });
  }

  /** Whether a call resolves, where it can be resolved, to a method of {@code Field}. */
  private static boolean isFieldAccessor(PsiMethodCallExpression use) {
    PsiMethod method = use.resolveMethod();
    PsiClass owner = method == null ? null : method.getContainingClass();
    return owner == null || "java.lang.reflect.Field".equals(owner.getQualifiedName());
  }

  /** The direct access for one use of a reflective handle, or {@code null}. */
  private static @Nullable Use useOf(PsiMethodCallExpression use, Found found) {
    String name = use.getMethodExpression().getReferenceName();
    if (name == null) {
      return null;
    }
    PsiExpression[] args = use.getArgumentList().getExpressions();
    PsiMember member = found.member();
    if (member instanceof PsiField field) {
      if (!isFieldAccessor(use)) {
        return null;
      }
      if (FIELD_READS.contains(name) && args.length == 1) {
        return new Use(use, target(field, args[0]) + "." + field.getName(), field, AccessKind.READ);
      }
      if (FIELD_WRITES.contains(name)
          && !field.hasModifierProperty(PsiModifier.FINAL)
          && args.length == 2
          && use.getParent() instanceof PsiExpressionStatement) {
        return new Use(
            use,
            target(field, args[0]) + "." + field.getName() + " = " + args[1].getText(),
            field,
            AccessKind.WRITE);
      }
      return null;
    }
    if (member instanceof PsiMethod method && method.isConstructor()) {
      String values = spread(args, 0);
      return name.equals("newInstance") && values != null
          ? new Use(
              use, "new " + typeName(found.owner()) + "(" + values + ")", method, AccessKind.NEW)
          : null;
    }
    if (member instanceof PsiMethod method) {
      String values = args.length >= 1 ? spread(args, 1) : null;
      return name.equals("invoke") && values != null && !isVoidValue(method, use)
          ? new Use(
              use,
              target(method, args[0]) + "." + method.getName() + "(" + values + ")",
              method,
              AccessKind.CALL)
          : null;
    }
    if (member instanceof PsiClass type) {
      if (name.equals("getEnumConstants") && args.length == 0 && type.isEnum()) {
        return new Use(use, typeName(type) + ".values()", type, AccessKind.REFERENCE);
      }
      // c.getDeclaredConstructor(A.class).newInstance(a)
      if ((name.equals("getDeclaredConstructor") || name.equals("getConstructor"))
          && use.getParent() instanceof PsiReferenceExpression select
          && "newInstance".equals(select.getReferenceName())
          && select.getParent() instanceof PsiMethodCallExpression creation) {
        PsiMethod constructor = constructorByTypes(type, classes(args, 0));
        String values = spread(creation.getArgumentList().getExpressions(), 0);
        if (constructor != null && values != null) {
          return new Use(
              creation, "new " + typeName(type) + "(" + values + ")", constructor, AccessKind.NEW);
        }
      }
      return null;
    }
    return null;
  }

  // ------------------------------------------------------------ builders

  /**
   * The rewrite of a one-call reflection use, unless it leaves a catch nothing throws into or a
   * checked exception nothing handles.
   */
  private static @Nullable Rewrite oneCall(
      PsiMember member, AccessKind kind, PsiMethodCallExpression call, String text) {
    return leavesBrokenTry(List.of(call)) || throwsUnhandled(member, call, List.of(call))
        ? null
        : new Rewrite(member, EnumSet.of(kind), call, () -> done(replace(call, text)));
  }

  private static @Nullable Rewrite read(
      PsiMethodCallExpression call, PsiExpression target, @Nullable String name) {
    PsiClass owner = classOf(target);
    PsiField field = owner == null || name == null ? null : owner.findFieldByName(name, true);
    if (field == null) {
      return null;
    }
    String text = target(field, target) + "." + name;
    return oneCall(field, AccessKind.READ, call, text);
  }

  private static @Nullable Rewrite write(
      PsiMethodCallExpression call,
      PsiExpression target,
      @Nullable String name,
      PsiExpression value) {
    PsiClass owner = classOf(target);
    PsiField field = owner == null || name == null ? null : owner.findFieldByName(name, true);
    if (field == null
        || field.hasModifierProperty(PsiModifier.FINAL)
        || !(call.getParent() instanceof PsiExpressionStatement)) {
      return null;
    }
    String text = target(field, target) + "." + name + " = " + value.getText();
    return oneCall(field, AccessKind.WRITE, call, text);
  }

  private static @Nullable Rewrite invoke(
      PsiMethodCallExpression call,
      PsiExpression target,
      @Nullable String name,
      PsiExpression[] args) {
    PsiClass owner = classOf(target);
    if (owner == null || name == null) {
      return null;
    }
    PsiExpression[] passed = passed(args);
    PsiMethod method = passed == null ? null : methodByArguments(owner, name, passed);
    if (method == null || isVoidValue(method, call)) {
      return null;
    }
    String text = target(method, target) + "." + name + "(" + texts(passed, 0) + ")";
    return oneCall(method, AccessKind.CALL, call, text);
  }

  private static @Nullable Rewrite construct(
      PsiMethodCallExpression call, @Nullable PsiExpression type, PsiExpression[] args) {
    PsiClass owner = classOf(type);
    PsiExpression[] passed = passed(args);
    PsiMethod constructor =
        owner == null || passed == null ? null : constructorByArguments(owner, passed);
    if (constructor == null) {
      return null;
    }
    String text = "new " + typeName(owner) + "(" + texts(passed, 0) + ")";
    return oneCall(constructor, AccessKind.NEW, call, text);
  }

  // ------------------------------------------------------------- helpers

  /**
   * {@code Owner} for a static member or a {@code Class} target, the target expression otherwise.
   */
  private static String target(PsiMember member, PsiExpression target) {
    PsiClass owner = member.getContainingClass();
    if (member.hasModifierProperty(PsiModifier.STATIC) || isClassValue(target)) {
      return owner == null ? target.getText() : typeName(owner);
    }
    return target instanceof PsiReferenceExpression || target instanceof PsiMethodCallExpression
        ? target.getText()
        : "(" + target.getText() + ")";
  }

  private static boolean isClassValue(PsiExpression expression) {
    return expression instanceof PsiClassObjectAccessExpression
        || (expression.getType() instanceof PsiClassType type
            && "java.lang.Class".equals(type.rawType().getCanonicalText()));
  }

  /** The class of a target: {@code X.class}, a {@code Class} value, or the static type. */
  private static @Nullable PsiClass classOf(@Nullable PsiExpression expression) {
    if (expression == null) {
      return null;
    }
    PsiExpression stripped = PsiUtil.skipParenthesizedExprDown(expression);
    if (stripped instanceof PsiClassObjectAccessExpression literal) {
      return PsiUtil.resolveClassInType(literal.getOperand().getType());
    }
    if (stripped instanceof PsiMethodCallExpression call
        && "getClass".equals(call.getMethodExpression().getReferenceName())) {
      PsiExpression qualifier = call.getMethodExpression().getQualifierExpression();
      return qualifier == null ? null : PsiUtil.resolveClassInType(qualifier.getType());
    }
    if (stripped instanceof PsiMethodCallExpression call
        && "forName".equals(call.getMethodExpression().getReferenceName())
        && call.getArgumentList().getExpressions().length >= 1) {
      return classByName(call, string(call.getArgumentList().getExpressions()[0]));
    }
    PsiType type = stripped == null ? null : stripped.getType();
    if (type instanceof PsiClassType classType
        && "java.lang.Class".equals(classType.rawType().getCanonicalText())
        && classType.getParameters().length == 1) {
      return PsiUtil.resolveClassInType(classType.getParameters()[0]);
    }
    return PsiUtil.resolveClassInType(type);
  }

  private static @Nullable PsiClass classByName(PsiElement context, @Nullable String binaryName) {
    if (binaryName == null) {
      return null;
    }
    return JavaPsiFacade.getInstance(context.getProject())
        .findClass(binaryName.replace('$', '.'), GlobalSearchScope.allScope(context.getProject()));
  }

  private static String typeName(PsiClass type) {
    String name = type.getQualifiedName();
    return name == null ? String.valueOf(type.getName()) : name;
  }

  private static @Nullable String string(@Nullable PsiExpression expression) {
    return expression instanceof PsiLiteralExpression literal
            && literal.getValue() instanceof String text
        ? text
        : null;
  }

  private static @Nullable PsiExpression argument(PsiMethodCallExpression call, int index) {
    PsiExpression[] args = call.getArgumentList().getExpressions();
    return index < args.length ? args[index] : null;
  }

  private static PsiExpression[] arguments(PsiMethodCallExpression call, int from) {
    PsiExpression[] args = call.getArgumentList().getExpressions();
    return from >= args.length ? new PsiExpression[0] : Arrays.copyOfRange(args, from, args.length);
  }

  private static String texts(PsiExpression[] args, int from) {
    List<String> texts = new ArrayList<>();
    for (int i = from; i < args.length; i++) {
      texts.add(args[i].getText());
    }
    return String.join(", ", texts);
  }

  /**
   * Whether the call's result is used although the method returns none. A method, not a
   * constructor: it has a return type.
   */
  private static boolean isVoidValue(PsiMethod method, PsiMethodCallExpression call) {
    return method.getReturnType().equalsToText("void")
        && !(call.getParent() instanceof PsiExpressionStatement);
  }

  /** The arguments of a varargs call, spread; {@code null} if they cannot be told. */
  private static @Nullable String spread(PsiExpression[] args, int from) {
    PsiExpression[] passed =
        passed(Arrays.copyOfRange(args, Math.min(from, args.length), args.length));
    return passed == null ? null : texts(passed, 0);
  }

  /**
   * The values a reflective varargs call ({@code Object...}) passes on. A single reference array is
   * the whole argument list, not one value: its elements if it is written out, {@code null} if it
   * is a variable or a call, whose length is not known here.
   */
  private static @Nullable PsiExpression[] passed(PsiExpression[] args) {
    if (args.length != 1
        || !(args[0].getType() instanceof PsiArrayType array)
        || array.getComponentType() instanceof PsiPrimitiveType) {
      return args;
    }
    return args[0] instanceof PsiNewExpression creation && creation.getArrayInitializer() != null
        ? creation.getArrayInitializer().getInitializers()
        : null;
  }

  /**
   * The class literals {@code X.class} of a parameter type list; {@code null} if not all literal.
   */
  private static @Nullable List<PsiType> classes(PsiExpression[] args, int from) {
    List<PsiType> types = new ArrayList<>();
    for (int i = from; i < args.length; i++) {
      if (!(args[i] instanceof PsiClassObjectAccessExpression literal)) {
        return null;
      }
      types.add(literal.getOperand().getType());
    }
    return types;
  }

  private static @Nullable PsiMethod methodByTypes(
      PsiClass owner, @Nullable String name, @Nullable List<PsiType> types) {
    if (name == null || types == null) {
      return null;
    }
    for (PsiMethod method : owner.findMethodsByName(name, false)) {
      // A constructor is found by the class's name too, but reflection never finds it as a method.
      if (!method.isConstructor() && matches(method, types)) {
        return method;
      }
    }
    return null;
  }

  private static @Nullable PsiMethod constructorByTypes(
      PsiClass owner, @Nullable List<PsiType> types) {
    if (types == null) {
      return null;
    }
    for (PsiMethod constructor : owner.getConstructors()) {
      if (matches(constructor, types)) {
        return constructor;
      }
    }
    return null;
  }

  private static boolean matches(PsiMethod method, List<PsiType> types) {
    var parameters = method.getParameterList().getParameters();
    if (parameters.length != types.size()) {
      return false;
    }
    for (int i = 0; i < parameters.length; i++) {
      PsiType erased = TypeConversionUtil.erasure(parameters[i].getType());
      if (!erased
          .getCanonicalText()
          .equals(TypeConversionUtil.erasure(types.get(i)).getCanonicalText())) {
        return false;
      }
    }
    return true;
  }

  private static @Nullable PsiMethod methodByArguments(
      PsiClass owner, String name, PsiExpression[] args) {
    PsiMethod single = null;
    for (PsiMethod method : owner.findMethodsByName(name, true)) {
      if (!method.isConstructor()
          && method.getParameterList().getParametersCount() == args.length) {
        if (single != null) {
          return null; // ambiguous by count; the user picks by hand
        }
        single = method;
      }
    }
    return single;
  }

  private static @Nullable PsiMethod constructorByArguments(PsiClass owner, PsiExpression[] args) {
    PsiMethod single = null;
    for (PsiMethod constructor : owner.getConstructors()) {
      if (constructor.getParameterList().getParametersCount() == args.length) {
        if (single != null) {
          return null;
        }
        single = constructor;
      }
    }
    return single;
  }

  private static List<PsiElement> done(PsiElement replaced) {
    return List.of(replaced);
  }

  /**
   * Tidies up after the rewrite and after the targets were opened: unwraps a {@code try} that only
   * caught reflection exceptions, drops imports that are no longer used and formats the changed
   * statements.
   */
  static void finish(List<PsiElement> code) {
    if (code.isEmpty()) {
      return;
    }
    var project = code.get(0).getProject();
    var file = code.get(0).getContainingFile();
    List<PsiElement> statements = new ArrayList<>();
    for (PsiElement element : code) {
      if (element.isValid()) {
        PsiStatement statement = PsiTreeUtil.getParentOfType(element, PsiStatement.class, false);
        statements.add(statement != null ? statement : element);
      }
    }
    List<PsiTryStatement> tries = deadCatchTries(statements, List.of());
    // Not reached today: canUnwrap already checked these tries; kept so a change of that check
    // leaves the tries in place instead of breaking the code.
    if (canUnwrapAll(tries, List.of())) {
      tries.forEach(ReflectionRewriter::unwrapTry);
    }
    if (file instanceof com.intellij.psi.PsiJavaFile javaFile) {
      com.intellij
          .psi
          .codeStyle
          .JavaCodeStyleManager
          .getInstance(project)
          .removeRedundantImports(javaFile);
    }
    for (PsiElement statement : statements) {
      if (statement.isValid()) {
        com.intellij
            .psi
            .codeStyle
            .JavaCodeStyleManager
            .getInstance(project)
            .shortenClassReferences(statement);
      }
    }
    PsiElement method = PsiTreeUtil.getParentOfType(code.get(0), com.intellij.psi.PsiMethod.class);
    if (method != null && method.isValid()) {
      com.intellij.psi.codeStyle.CodeStyleManager.getInstance(project).reformat(method);
    }
  }

  /** Replaces an expression, dropping a cast the new expression makes redundant. */
  private static PsiElement replace(PsiExpression expression, String text) {
    PsiElementFactory factory = JavaPsiFacade.getElementFactory(expression.getProject());
    PsiElement outer = expression;
    while (outer.getParent() instanceof PsiParenthesizedExpression parenthesized) {
      outer = parenthesized;
    }
    PsiExpression created = factory.createExpressionFromText(text, expression);
    if (outer.getParent() instanceof PsiTypeCastExpression cast) {
      PsiTypeElement castType = cast.getCastType();
      PsiType createdType = created.getType();
      if (castType != null
          && createdType != null
          && TypeConversionUtil.isAssignable(castType.getType(), createdType)
          && (castType.getType().equals(createdType)
              || castType.getType().equals(TypeConversionUtil.erasure(createdType))
              || (castType.getType().getCanonicalText().equals(boxedName(createdType))
                  && !isQualifier(cast)))) {
        return cast.replace(created);
      }
    }
    return outer.replace(created);
  }

  /**
   * Whether the expression's value is the qualifier of a member access, such as {@code ((Integer)
   * value).toString()}: a boxing cast there stays, a primitive has no members.
   */
  private static boolean isQualifier(PsiExpression expression) {
    PsiElement outer = expression;
    while (outer.getParent() instanceof PsiParenthesizedExpression parenthesized) {
      outer = parenthesized;
    }
    // The only expression a reference expression holds is its qualifier.
    return outer.getParent() instanceof PsiReferenceExpression;
  }

  private static @Nullable String boxedName(PsiType type) {
    return type instanceof com.intellij.psi.PsiPrimitiveType primitive
        ? primitive.getBoxedTypeName()
        : null;
  }

  /**
   * The {@code try} statements whose catch clauses name a reflection exception that nothing in the
   * body throws any more once the replaced elements are gone: every enclosing {@code try} of the
   * start elements that has such a catch clause and no other reflection left in its body.
   */
  private static List<PsiTryStatement> deadCatchTries(
      Collection<? extends PsiElement> starts, Collection<? extends PsiElement> replaced) {
    List<PsiTryStatement> tries = new ArrayList<>();
    for (PsiElement start : starts) {
      PsiElement child = start;
      for (PsiElement current = start.getParent(); current != null; current = current.getParent()) {
        if (current instanceof PsiTryStatement tryStatement
            && child == tryStatement.getTryBlock()
            && catchesReflectionException(tryStatement)
            && hasDeadCatch(tryStatement, replaced)
            && !tries.contains(tryStatement)) {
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
  private static boolean canUnwrapAll(
      List<PsiTryStatement> tries, Collection<? extends PsiElement> replaced) {
    for (PsiTryStatement tryStatement : tries) {
      if (!canUnwrap(tryStatement, replaced)) {
        return false;
      }
      for (PsiTryStatement other : tries) {
        if (other != tryStatement && PsiTreeUtil.isAncestor(tryStatement, other, true)) {
          return false;
        }
      }
    }
    return true;
  }

  /**
   * A {@code try} that only caught reflection exceptions and no longer needs to is unwrapped. Its
   * body is there: {@link #deadCatchTries} finds only tries whose body holds the rewritten code.
   */
  private static void unwrapTry(PsiTryStatement tryStatement) {
    PsiCodeBlock body = tryStatement.getTryBlock();
    PsiElement parent = tryStatement.getParent();
    PsiStatement[] statements = body.getStatements();
    if (statements.length == 0) {
      tryStatement.delete();
      return;
    }
    if (parent instanceof PsiCodeBlock) {
      parent.addRangeBefore(statements[0], statements[statements.length - 1], tryStatement);
      tryStatement.delete();
    } else {
      PsiElementFactory factory = JavaPsiFacade.getElementFactory(tryStatement.getProject());
      PsiBlockStatement block =
          (PsiBlockStatement) factory.createStatementFromText("{}", tryStatement);
      block.getCodeBlock().addRange(statements[0], statements[statements.length - 1]);
      tryStatement.replace(block);
    }
  }

  private static boolean catchesReflectionException(PsiTryStatement tryStatement) {
    return reflectionCatches(tryStatement, true);
  }

  private static boolean catchesOnlyReflectionExceptions(PsiTryStatement tryStatement) {
    return reflectionCatches(tryStatement, false);
  }

  /**
   * Whether any (or, if not {@code any}, every) caught type of a {@code try} is a reflection one.
   */
  private static boolean reflectionCatches(PsiTryStatement tryStatement, boolean any) {
    for (PsiCatchSection section : tryStatement.getCatchSections()) {
      PsiType caught = section.getCatchType();
      if (caught == null) {
        if (any) {
          continue;
        }
        return false;
      }
      for (String name : caught.getCanonicalText().split("\\s*\\|\\s*")) {
        if (REFLECTIVE_EXCEPTIONS.contains(name) == any) {
          return any;
        }
      }
    }
    return !any;
  }

  /**
   * Whether unwrapping a {@code try} keeps the code's meaning and compiles. It has neither a {@code
   * finally} nor resources. Its catch clauses disappear, so each must name only reflection
   * exceptions and be trivial ({@link #isTrivial}). The locals declared in its body move to the
   * enclosing block, so none may share a name with any other declaration in that block, however
   * deeply nested, the ones of other tries included. What the rewrite removes ({@code replaced})
   * does not count.
   */
  private static boolean canUnwrap(
      PsiTryStatement tryStatement, Collection<? extends PsiElement> replaced) {
    PsiCodeBlock body = tryStatement.getTryBlock();
    if (stillThrowsCaught(tryStatement, replaced)
        || tryStatement.getFinallyBlock() != null
        || tryStatement.getResourceList() != null
        || !catchesOnlyReflectionExceptions(tryStatement)) {
      return false;
    }
    for (PsiCatchSection section : tryStatement.getCatchSections()) {
      if (!isTrivial(section)) {
        return false;
      }
    }
    if (!(tryStatement.getParent() instanceof PsiCodeBlock parent)) {
      return true;
    }
    Set<String> hoisted = new HashSet<>();
    for (PsiStatement statement : body.getStatements()) {
      if (!isReplaced(statement, replaced)) {
        hoisted.addAll(declaredNames(statement));
      }
    }
    for (PsiNamedElement element :
        PsiTreeUtil.<PsiNamedElement>findChildrenOfAnyType(
            parent, PsiVariable.class, PsiClass.class)) {
      if (element.getName() != null
          && hoisted.contains(element.getName())
          && !PsiTreeUtil.isAncestor(tryStatement, element, false)
          && !isReplaced(element, replaced)) {
        return false;
      }
    }
    return true;
  }

  private static boolean isReplaced(PsiElement element, Collection<? extends PsiElement> replaced) {
    return replaced.stream().anyMatch(node -> PsiTreeUtil.isAncestor(node, element, false));
  }

  private static List<String> declaredNames(PsiStatement statement) {
    List<String> names = new ArrayList<>();
    if (statement instanceof PsiDeclarationStatement declaration) {
      for (PsiElement element : declaration.getDeclaredElements()) {
        if (element instanceof PsiNamedElement named && named.getName() != null) {
          names.add(named.getName());
        }
      }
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
  private static boolean isTrivial(PsiCatchSection section) {
    PsiParameter parameter = section.getParameter();
    PsiCodeBlock block = section.getCatchBlock();
    // parameter and block are missing only in broken code, which is not rewritten; kept so such a
    // clause counts as not trivial instead of throwing.
    if (parameter == null || block == null || block.getStatementCount() != 1) {
      return false;
    }
    PsiStatement statement = block.getStatements()[0];
    if (statement instanceof PsiThrowStatement thrown) {
      PsiExpression exception = thrown.getException();
      if (exception instanceof PsiNewExpression created) {
        PsiExpressionList arguments = created.getArgumentList();
        return created.getAnonymousClass() == null
            && created.getQualifier() == null
            && (arguments == null || isOpaque(arguments.getExpressions(), parameter));
      }
      return isOpaque(exception, parameter);
    }
    return statement instanceof PsiExpressionStatement expression
        && expression.getExpression() instanceof PsiMethodCallExpression call
        && "fail".equals(call.getMethodExpression().getReferenceName())
        && isOpaque(call.getArgumentList().getExpressions(), parameter);
  }

  private static boolean isOpaque(PsiExpression[] expressions, PsiParameter parameter) {
    return Arrays.stream(expressions).allMatch(expression -> isOpaque(expression, parameter));
  }

  private static boolean isOpaque(@Nullable PsiExpression expression, PsiParameter parameter) {
    return expression instanceof PsiLiteralExpression
        || expression instanceof PsiReferenceExpression reference
            && reference.getQualifierExpression() == null
            && reference.resolve() == parameter
        || expression instanceof PsiPolyadicExpression sum
            && isOpaque(sum.getOperands(), parameter);
  }

  /**
   * Whether the rewrite would leave a {@code try} that cannot stay and cannot be unwrapped: a catch
   * clause names a reflection exception that nothing in the body throws once the {@code replaced}
   * elements are gone, so the compiler would reject it, and {@link #canUnwrapAll} refuses to drop
   * it. Such a rewrite is not offered.
   */
  private static boolean leavesBrokenTry(Collection<? extends PsiElement> replaced) {
    return !canUnwrapAll(deadCatchTries(replaced, replaced), replaced);
  }

  /**
   * Whether the direct call or creation of {@code target} that replaces {@code site} would throw a
   * checked exception that nothing handles there: neither a {@code try} that stays nor the
   * enclosing method or lambda. Reflection wraps the target's exceptions, so code that compiled may
   * not handle them. A {@code try} the rewrite unwraps ({@link #deadCatchTries}; {@link
   * #leavesBrokenTry} allows no nesting) handles nothing afterwards, so the check starts above it.
   */
  private static boolean throwsUnhandled(
      PsiMember target, PsiElement site, Collection<? extends PsiElement> replaced) {
    if (!(target instanceof PsiMethod method)) {
      return false;
    }
    List<PsiTryStatement> unwrapped = deadCatchTries(List.of(site), replaced);
    PsiElement place = unwrapped.isEmpty() ? site : unwrapped.get(0);
    return Arrays.stream(method.getThrowsList().getReferencedTypes())
        .anyMatch(thrown ->
            !ExceptionUtil.isUncheckedException(thrown) && !ExceptionUtil.isHandled(thrown, place));
  }

  /**
   * Whether something that stays in the body of a {@code try} still throws one of its reflection
   * exceptions, or a supertype or subtype of it, that nothing inside the body catches first: then
   * the catch clause is still needed.
   */
  private static boolean stillThrowsCaught(
      PsiTryStatement tryStatement, Collection<? extends PsiElement> replaced) {
    List<PsiType> escaping = escaping(tryStatement, replaced);
    return reflectiveCatches(tryStatement).stream()
        .anyMatch(caught -> escaping.stream().anyMatch(thrown -> related(caught, thrown)));
  }

  /**
   * Whether a reflection exception of a catch clause, one alternative of a multi-catch included, is
   * thrown by nothing that stays in the body: the compiler rejects it, so the {@code try} cannot be
   * kept as it is.
   */
  private static boolean hasDeadCatch(
      PsiTryStatement tryStatement, Collection<? extends PsiElement> replaced) {
    List<PsiType> escaping = escaping(tryStatement, replaced);
    return reflectiveCatches(tryStatement).stream()
        .anyMatch(caught -> escaping.stream().noneMatch(thrown -> related(caught, thrown)));
  }

  private static List<PsiType> reflectiveCatches(PsiTryStatement tryStatement) {
    List<PsiType> caught = new ArrayList<>();
    for (PsiCatchSection section : tryStatement.getCatchSections()) {
      for (PsiType type : caughtTypes(section)) {
        if (REFLECTIVE_EXCEPTIONS.contains(type.getCanonicalText())) {
          caught.add(type);
        }
      }
    }
    return caught;
  }

  /**
   * What the code that stays in the body of a {@code try} throws out of it. The body of a lambda,
   * an anonymous class or a local class throws when it runs, not out of the {@code try}. Only tries
   * with a body get here ({@link #deadCatchTries}).
   */
  private static List<PsiType> escaping(
      PsiTryStatement tryStatement, Collection<? extends PsiElement> replaced) {
    PsiCodeBlock body = tryStatement.getTryBlock();
    List<PsiType> escaping = new ArrayList<>();
    for (PsiElement element :
        PsiTreeUtil.findChildrenOfAnyType(
            body, PsiMethodCallExpression.class, PsiNewExpression.class, PsiThrowStatement.class)) {
      if (isReplaced(element, replaced) || inDeferredBody(element, body)) {
        continue;
      }
      for (PsiType thrown : thrownBy(element)) {
        if (!caughtBetween(element, body, thrown)) {
          escaping.add(thrown);
        }
      }
    }
    return escaping;
  }

  /**
   * Whether the element sits in the body of a lambda, an anonymous class or a local class inside
   * the {@code try}. The arguments of an anonymous class's creation are evaluated by the {@code
   * try} itself.
   */
  private static boolean inDeferredBody(PsiElement element, PsiCodeBlock body) {
    PsiElement scope =
        PsiTreeUtil.getParentOfType(element, PsiLambdaExpression.class, PsiClass.class);
    while (scope != null && PsiTreeUtil.isAncestor(body, scope, true)) {
      boolean creationArgument =
          scope instanceof PsiAnonymousClass anonymous
              && PsiTreeUtil.isAncestor(anonymous.getArgumentList(), element, false);
      if (!creationArgument) {
        return true;
      }
      scope = PsiTreeUtil.getParentOfType(scope, PsiLambdaExpression.class, PsiClass.class);
    }
    return false;
  }

  /** The exceptions a call, a creation or a {@code throw} declares or throws. */
  private static List<PsiType> thrownBy(PsiElement element) {
    PsiMethod method =
        element instanceof PsiMethodCallExpression call
            ? call.resolveMethod()
            : element instanceof PsiNewExpression creation ? creation.resolveConstructor() : null;
    if (method != null) {
      // a generic throws type is the one the call gives or infers, not the declared variable
      PsiSubstitutor substitutor =
          element instanceof PsiMethodCallExpression call
              ? call.resolveMethodGenerics().getSubstitutor()
              : PsiSubstitutor.EMPTY;
      return Arrays.stream(method.getThrowsList().getReferencedTypes())
          .<PsiType>map(substitutor::substitute)
          .toList();
    }
    if (element instanceof PsiThrowStatement thrown && thrown.getException() != null) {
      PsiType type = thrown.getException().getType();
      return type == null ? List.of() : List.of(type);
    }
    return List.of();
  }

  /** Whether a {@code try} between the element and the body catches the exception. */
  private static boolean caughtBetween(PsiElement element, PsiCodeBlock body, PsiType thrown) {
    PsiElement child = element;
    // The element is in the body: the walk up reaches it.
    for (PsiElement current = element.getParent(); current != body; current = current.getParent()) {
      if (current instanceof PsiTryStatement inner && child == inner.getTryBlock()) {
        for (PsiCatchSection section : inner.getCatchSections()) {
          if (caughtTypes(section).stream().anyMatch(type -> type.isAssignableFrom(thrown))) {
            return true;
          }
        }
      }
      child = current;
    }
    return false;
  }

  /** The types of a catch clause, one per alternative of a multi-catch. */
  private static List<PsiType> caughtTypes(PsiCatchSection section) {
    PsiParameter parameter = section.getParameter();
    PsiTypeElement element = parameter == null ? null : parameter.getTypeElement();
    if (element == null) {
      return List.of();
    }
    List<PsiTypeElement> alternatives =
        PsiTreeUtil.getChildrenOfTypeAsList(element, PsiTypeElement.class);
    return alternatives.isEmpty()
        ? List.of(element.getType())
        : alternatives.stream().map(PsiTypeElement::getType).toList();
  }

  /** A type variable counts as its bound: it may be any exception the bound allows. */
  private static boolean related(PsiType caught, PsiType thrown) {
    PsiType bound = TypeConversionUtil.erasure(thrown);
    return caught.isAssignableFrom(bound) || bound.isAssignableFrom(caught);
  }

  /** {@code PsiTypes} without the platform helper, which moved between releases. */
  private static final class PsiTypes {
    private PsiTypes() {}

    static boolean isBoolean(@Nullable PsiType type) {
      return type != null
          && (type.equalsToText("boolean") || type.equalsToText("java.lang.Boolean"));
    }
  }
}
