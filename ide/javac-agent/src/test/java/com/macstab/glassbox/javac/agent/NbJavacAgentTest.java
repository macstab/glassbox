/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.javac.agent;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.jar.Attributes;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;
import java.util.jar.Manifest;

import javax.tools.JavaCompiler;
import javax.tools.ToolProvider;

/**
 * The cases of {@link JavacAgentTest} with nb-javac, the compiler of NetBeans, loaded as NetBeans
 * loads it: by a class loader of its own that hides the JDK's compiler and its APIs ({@code
 * javax.lang.model}, {@code javax.tools}, {@code com.sun.source}, …) and takes nb-javac's copies
 * instead, as the module {@code org.netbeans.libs.nbjavacapi} declares with {@code
 * OpenIDE-Module-Hide-Classpath-Packages}. The agent's own classes are not visible from there.
 */
class NbJavacAgentTest extends JavacAgentTest {

  @Override
  void compiler(List<String> command) throws Exception {
    command.add("-cp");
    command.add(launcher().toString());
    command.add("NbJavac");
    command.add(System.getProperty("glassbox.nbJavac"));
  }

  @Override
  void theTreesApiOfCodeCompletionSeesOpenedMembersInTestCodeOnly() {
    // The probe runs the JDK's compiler API in a source-file program; NetBeans' completion with
    // nb-javac uses the same woven Resolve as the compiles of the other cases.
  }

  /** A launcher that runs nb-javac's {@code com.sun.tools.javac.Main} in a NetBeans-like loader. */
  private Path launcher() throws Exception {
    Path work = Files.createDirectories(dir.resolve("nb-javac"));
    Path jar = work.resolve("nb-javac-launcher.jar");
    if (Files.exists(jar)) {
      return jar;
    }
    Path source = work.resolve("NbJavac.java");
    Files.writeString(
        source,
        """
        import java.io.File;
        import java.lang.reflect.Method;
        import java.net.URL;
        import java.net.URLClassLoader;
        import java.nio.file.Path;
        import java.util.Arrays;
        import java.util.List;
        public final class NbJavac {
          private static final List<String> HIDDEN = List.of(
              "com.sun.source.", "javax.annotation.processing.", "javax.lang.model.",
              "javax.tools.", "com.sun.tools.javac.", "com.sun.tools.javap.",
              "com.sun.tools.classfile.", "com.sun.tools.doclint.");
          public static void main(String[] args) throws Exception {
            String[] jars = args[0].split(File.pathSeparator);
            URL[] urls = new URL[jars.length];
            for (int i = 0; i < jars.length; i++) {
              urls[i] = Path.of(jars[i]).toUri().toURL();
            }
            ClassLoader loader = new URLClassLoader(urls, ClassLoader.getPlatformClassLoader()) {
              @Override
              protected Class<?> loadClass(String name, boolean resolve)
                  throws ClassNotFoundException {
                if (HIDDEN.stream().noneMatch(name::startsWith)) {
                  return super.loadClass(name, resolve);
                }
                synchronized (getClassLoadingLock(name)) {
                  Class<?> type = findLoadedClass(name);
                  if (type == null) {
                    type = findClass(name);
                  }
                  if (resolve) {
                    resolveClass(type);
                  }
                  return type;
                }
              }
            };
            Thread.currentThread().setContextClassLoader(loader);
            Method compile =
                loader.loadClass("com.sun.tools.javac.Main").getMethod("compile", String[].class);
            Object[] arguments = {Arrays.copyOfRange(args, 1, args.length)};
            System.exit((Integer) compile.invoke(null, arguments));
          }
        }
        """);
    JavaCompiler compiler = ToolProvider.getSystemJavaCompiler();
    if (compiler.run(null, null, null, "-d", work.toString(), source.toString()) != 0) {
      throw new IllegalStateException("GlassBox: cannot compile the nb-javac launcher");
    }
    Manifest manifest = new Manifest();
    manifest.getMainAttributes().put(Attributes.Name.MANIFEST_VERSION, "1.0");
    try (JarOutputStream out = new JarOutputStream(Files.newOutputStream(jar), manifest)) {
      for (String name : List.of("NbJavac.class", "NbJavac$1.class")) {
        out.putNextEntry(new JarEntry(name));
        out.write(Files.readAllBytes(work.resolve(name)));
        out.closeEntry();
      }
    }
    return jar;
  }
}
