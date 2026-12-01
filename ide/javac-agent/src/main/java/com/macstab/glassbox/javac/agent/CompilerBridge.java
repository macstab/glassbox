/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.javac.agent;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.util.Map;
import java.util.WeakHashMap;

import javax.lang.model.element.Element;
import javax.tools.Diagnostic;

import org.jspecify.annotations.Nullable;

/**
 * Runs {@link JavacAccess} against the compiler API the compiler itself uses.
 *
 * <p>The JDK's javac implements the JDK's {@code javax.lang.model} and {@code javax.tools}, which
 * the agent sees too. NetBeans hides them from nb-javac and gives it nb-javac's own copies ({@code
 * OpenIDE-Module-Hide-Classpath-Packages}), so nb-javac's symbols are no {@code Element} the agent
 * knows. For such a compiler, {@link JavacAccess} and {@link JavacElements} are defined once more,
 * in a class loader whose parent is the compiler's: there they see the compiler's API. The rules
 * and the rest of GlassBox stay the agent's.
 */
final class CompilerBridge {

  /** The classes that work with the compiler's API, copied for each compiler that has its own. */
  private static final String ACCESS = JavacAccess.class.getName();

  private static final String ELEMENTS = JavacElements.class.getName();

  private static final MethodType DECISION =
      MethodType.methodType(boolean.class, Object.class, Object.class);

  private static final MethodType DIAGNOSTIC = MethodType.methodType(boolean.class, Object.class);

  /**
   * The copies, per class loader of a compiler. A copy keeps its compiler's loader alive; a
   * compiler is loaded once per IDE session.
   */
  private static final Map<ClassLoader, MethodHandle[]> COPIES = new WeakHashMap<>();

  private CompilerBridge() {}

  /** {@link JavacAccess#allows}, for the compiler of {@code symbol}. */
  static boolean allows(Object symbol, Object env) throws Throwable {
    if (symbol instanceof Element) {
      return JavacAccess.allows(symbol, env);
    }
    MethodHandle[] copy = copyFor(symbol);
    return copy != null && (boolean) copy[0].invokeExact(symbol, env);
  }

  /** {@link JavacAccess#dropsDiagnostic}, for the compiler of {@code diagnostic}. */
  static boolean dropsDiagnostic(Object diagnostic) throws Throwable {
    if (diagnostic instanceof Diagnostic<?>) {
      return JavacAccess.dropsDiagnostic(diagnostic);
    }
    MethodHandle[] copy = copyFor(diagnostic);
    return copy != null && (boolean) copy[1].invokeExact(diagnostic);
  }

  private static MethodHandle @Nullable [] copyFor(Object compilerObject)
      throws ReflectiveOperationException {
    ClassLoader compiler = compilerObject.getClass().getClassLoader();
    if (compiler == null) {
      return null;
    }
    synchronized (COPIES) {
      MethodHandle[] copy = COPIES.get(compiler);
      if (copy == null) {
        Class<?> access = Class.forName(ACCESS, true, new Copies(compiler));
        MethodHandles.Lookup lookup = MethodHandles.privateLookupIn(access, MethodHandles.lookup());
        copy =
            new MethodHandle[] {
              lookup.findStatic(access, "allows", DECISION),
              lookup.findStatic(access, "dropsDiagnostic", DIAGNOSTIC)
            };
        COPIES.put(compiler, copy);
      }
      return copy;
    }
  }

  /**
   * Defines {@link JavacAccess} and {@link JavacElements} from the agent's class files; GlassBox's
   * other classes come from the agent, everything else from the compiler's loader.
   */
  private static final class Copies extends ClassLoader {
    private final ClassLoader agent = CompilerBridge.class.getClassLoader();

    Copies(ClassLoader compiler) {
      super("glassbox-compiler-bridge", compiler);
    }

    @Override
    protected Class<?> loadClass(String name, boolean resolve) throws ClassNotFoundException {
      if (!copied(name)) {
        return name.startsWith("com.macstab.glassbox.")
            ? agent.loadClass(name)
            : super.loadClass(name, resolve);
      }
      synchronized (getClassLoadingLock(name)) {
        Class<?> type = findLoadedClass(name);
        if (type == null) {
          byte[] bytes = classFile(name);
          type =
              defineClass(name, bytes, 0, bytes.length, CompilerBridge.class.getProtectionDomain());
        }
        if (resolve) {
          resolveClass(type);
        }
        return type;
      }
    }

    private static boolean copied(String name) {
      return name.equals(ACCESS)
          || name.startsWith(ACCESS + "$")
          || name.equals(ELEMENTS)
          || name.startsWith(ELEMENTS + "$");
    }

    private byte[] classFile(String name) throws ClassNotFoundException {
      try (InputStream in = agent.getResourceAsStream(name.replace('.', '/') + ".class")) {
        if (in == null) {
          throw new ClassNotFoundException(name);
        }
        return in.readAllBytes();
      } catch (IOException e) {
        throw new UncheckedIOException(e);
      }
    }
  }
}
