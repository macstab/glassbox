/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.jdt.fixes;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import javax.tools.ToolProvider;

import org.eclipse.jdt.core.JavaCore;
import org.eclipse.jdt.core.compiler.IProblem;
import org.eclipse.jdt.core.dom.AST;
import org.eclipse.jdt.core.dom.ASTParser;
import org.eclipse.jdt.core.dom.CompilationUnit;
import org.eclipse.jdt.core.dom.FileASTRequestor;
import org.eclipse.jdt.core.dom.IBinding;
import org.eclipse.jdt.core.dom.ITypeBinding;
import org.eclipse.jface.text.Document;
import org.jspecify.annotations.Nullable;

import com.macstab.glassbox.rules.Policy;

/**
 * A project for the tests, without Eclipse: main sources, test sources and a library jar, parsed
 * together with bindings by the Eclipse compiler, as the IDE does.
 */
final class Workspace implements GlassBoxFixes.Project {

  static final String ANNOTATIONS =
      """
      package com.macstab.glassbox;
      public @interface GlassBox {
        String PACKAGE = "package";
        String OVERRIDE = "override";
        String FRAMEWORK = "framework";
        String value() default "";
        String until() default "";
        String[] accept() default {};
        String visibility() default "public";
        boolean all() default false;
        boolean fields() default false;
        boolean methods() default false;
        boolean constructors() default false;
        boolean types() default false;
        boolean unseal() default false;
      }
      """;

  static final String API =
      """
      package com.macstab.glassbox.api;
      public @interface GlassBoxFor {
        Class<?> type() default void.class;
        String typeName() default "";
        String[] methods() default {};
        String[] fields() default {};
        String[] constructors() default {};
        String[] types() default {};
        boolean inherited() default false;
        String reason() default "";
        Conflict[] accept() default {};
      }
      """;

  static final String CONFLICT =
      """
      package com.macstab.glassbox.api;
      public enum Conflict { OVERRIDE, FRAMEWORK }
      """;

  private final Path root;
  private final Map<String, String> sources = new LinkedHashMap<>();
  private final Map<String, CompilationUnit> units = new LinkedHashMap<>();
  private final Map<String, ITypeBinding> libraryTypes = new LinkedHashMap<>();
  private final Map<CompilationUnit, String> freshUnits = new LinkedHashMap<>();
  private Path library;
  private boolean freshSessions;
  private Policy policy = Policy.defaults();

  Workspace(Path root) {
    this.root = root;
    main("com/macstab/glassbox/GlassBox.java", ANNOTATIONS);
    test("com/macstab/glassbox/api/GlassBoxFor.java", API);
    test("com/macstab/glassbox/api/Conflict.java", CONFLICT);
  }

  /** The project's policy, as the build would have written it. */
  Workspace policy(Policy policy) {
    this.policy = policy;
    return this;
  }

  Workspace main(String path, String source) {
    sources.put("main/" + path, source);
    return this;
  }

  Workspace test(String path, String source) {
    sources.put("test/" + path, source);
    return this;
  }

  /**
   * Makes {@link #sessionFor} parse a fresh AST on every call, as {@link JavaModelProject} does,
   * instead of handing out the unit {@link #parse} cached: two targets of the same file then get
   * two different {@code CompilationUnit} objects, as in Eclipse and the Java language server.
   */
  Workspace freshSessions() {
    freshSessions = true;
    return this;
  }

  /**
   * Compiles a library into a class folder; its types are found as binaries, as in the IDE. A
   * folder, not a jar: the compiler keeps a jar open, and Windows cannot delete an open file when
   * the test's temporary directory is cleaned up.
   */
  Workspace library(Map<String, String> librarySources) {
    try {
      Path src = Files.createDirectories(root.resolve("library-src"));
      Path classes = Files.createDirectories(root.resolve("library-classes"));
      List<String> arguments =
          new ArrayList<>(List.of("--release", "17", "-d", classes.toString()));
      for (Map.Entry<String, String> source : librarySources.entrySet()) {
        Path file = src.resolve(source.getKey());
        Files.createDirectories(file.getParent());
        Files.writeString(file, source.getValue());
        arguments.add(file.toString());
      }
      if (ToolProvider.getSystemJavaCompiler()
              .run(null, null, null, arguments.toArray(String[]::new))
          != 0) {
        throw new AssertionError("library does not compile");
      }
      library = classes;
      return this;
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }

  /** Parses everything; library types listed in {@code libraryBinaryNames} become findable. */
  Workspace parse(String... libraryBinaryNames) {
    try {
      List<String> paths = new ArrayList<>();
      for (Map.Entry<String, String> source : sources.entrySet()) {
        Path file = root.resolve("src").resolve(source.getKey());
        Files.createDirectories(file.getParent());
        Files.writeString(file, source.getValue(), StandardCharsets.UTF_8);
        paths.add(file.toString());
      }
      ASTParser parser = ASTParser.newParser(AST.getJLSLatest());
      Map<String, String> options = JavaCore.getOptions();
      JavaCore.setComplianceOptions("17", options);
      parser.setCompilerOptions(options);
      parser.setResolveBindings(true);
      parser.setBindingsRecovery(true);
      parser.setEnvironment(
          library == null ? new String[0] : new String[] {library.toString()},
          new String[] {root.resolve("src/main").toString(), root.resolve("src/test").toString()},
          null,
          true);
      String[] keys = new String[libraryBinaryNames.length];
      for (int i = 0; i < keys.length; i++) {
        keys[i] = "L" + libraryBinaryNames[i].replace('.', '/') + ";";
      }
      parser.createASTs(
          paths.toArray(String[]::new),
          null,
          keys,
          new FileASTRequestor() {
            @Override
            public void acceptAST(String sourceFilePath, CompilationUnit ast) {
              String relative =
                  root.resolve("src")
                      .relativize(Path.of(sourceFilePath))
                      .toString()
                      .replace('\\', '/');
              units.put(relative, ast);
            }

            @Override
            public void acceptBinding(String bindingKey, IBinding binding) {
              if (binding instanceof ITypeBinding type) {
                libraryTypes.put(type.getBinaryName(), type);
              }
            }
          },
          null);
      return this;
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }

  CompilationUnit unit(String path) {
    CompilationUnit unit = units.get(path);
    if (unit == null) {
      throw new AssertionError("no unit " + path + " in " + units.keySet());
    }
    return unit;
  }

  String source(String path) {
    return sources.get(path);
  }

  /** The problems the Eclipse compiler reports for a unit, as {@code id: message}. */
  List<String> problems(String path) {
    List<String> result = new ArrayList<>();
    for (IProblem problem : unit(path).getProblems()) {
      if (problem.isError()) {
        result.add(problem.getID() + ": " + problem.getMessage());
      }
    }
    return result;
  }

  /** Applies the changes of a fix and returns the new texts by path. */
  Map<String, String> apply(GlassBoxFixes.Fix fix) {
    Map<String, String> result = new LinkedHashMap<>();
    for (GlassBoxFixes.Change change : fix.changes()) {
      String path = pathOf(change.unit());
      Document document = new Document(sources.get(path));
      try {
        change.edit().apply(document);
      } catch (Exception e) {
        throw new AssertionError("edit does not apply to " + path, e);
      }
      result.put(path, document.get());
    }
    return result;
  }

  int offset(String path, String marker) {
    int offset = sources.get(path).indexOf(marker);
    if (offset < 0) {
      throw new AssertionError("no " + marker + " in " + path);
    }
    return offset + 1;
  }

  String pathOf(CompilationUnit unit) {
    String fresh = freshUnits.get(unit);
    if (fresh != null) {
      return fresh;
    }
    return units.entrySet().stream()
        .filter(entry -> entry.getValue() == unit)
        .map(Map.Entry::getKey)
        .findFirst()
        .orElseThrow();
  }

  @Override
  public Openers.Origin originOf(ITypeBinding type) {
    if (!type.isFromSource()) {
      return Openers.Origin.LIBRARY;
    }
    String top = topLevel(type).getQualifiedName().replace('.', '/') + ".java";
    return units.containsKey("test/" + top)
        ? Openers.Origin.TEST_SOURCE
        : Openers.Origin.MAIN_SOURCE;
  }

  @Override
  public @Nullable Session sessionFor(ITypeBinding type) {
    String path = "main/" + topLevel(type).getQualifiedName().replace('.', '/') + ".java";
    if (!sources.containsKey(path)) {
      return null;
    }
    CompilationUnit unit = freshSessions ? reparse(path) : units.get(path);
    return unit == null ? null : new Session(unit, sources.get(path));
  }

  /** Parses {@code path} again, on its own, the way {@link JavaModelProject#parse} does. */
  private CompilationUnit reparse(String path) {
    ASTParser parser = ASTParser.newParser(AST.getJLSLatest());
    Map<String, String> options = JavaCore.getOptions();
    JavaCore.setComplianceOptions("17", options);
    parser.setCompilerOptions(options);
    parser.setResolveBindings(true);
    parser.setBindingsRecovery(true);
    parser.setEnvironment(
        library == null ? new String[0] : new String[] {library.toString()},
        new String[] {root.resolve("src/main").toString(), root.resolve("src/test").toString()},
        null,
        true);
    // The file's own path, as createASTs names the first parse: a relative name with '/' does not
    // match the source path on Windows, and the compiler would load the type a second time.
    parser.setUnitName(root.resolve("src").resolve(path).toString());
    parser.setSource(sources.get(path).toCharArray());
    CompilationUnit unit = (CompilationUnit) parser.createAST(null);
    freshUnits.put(unit, path);
    return unit;
  }

  @Override
  public Policy policy() {
    return policy;
  }

  @Override
  public List<ITypeBinding> subclassesOf(ITypeBinding type) {
    List<ITypeBinding> result = new ArrayList<>();
    for (CompilationUnit unit : units.values()) {
      unit.accept(
          new org.eclipse.jdt.core.dom.ASTVisitor() {
            @Override
            public boolean visit(org.eclipse.jdt.core.dom.TypeDeclaration node) {
              ITypeBinding binding = node.resolveBinding();
              for (ITypeBinding current = binding == null ? null : binding.getSuperclass();
                  current != null;
                  current = current.getSuperclass()) {
                if (current.getErasure().getKey().equals(type.getErasure().getKey())) {
                  result.add(binding);
                  break;
                }
              }
              return true;
            }
          });
    }
    return result;
  }

  @Override
  public @Nullable ITypeBinding find(String binaryName) {
    ITypeBinding library = libraryTypes.get(binaryName);
    if (library != null) {
      return library;
    }
    for (CompilationUnit unit : units.values()) {
      ITypeBinding found = findIn(unit, binaryName);
      if (found != null) {
        return found;
      }
    }
    return null;
  }

  private static @Nullable ITypeBinding findIn(CompilationUnit unit, String binaryName) {
    ITypeBinding[] found = {null};
    unit.accept(
        new org.eclipse.jdt.core.dom.ASTVisitor() {
          @Override
          public boolean visit(org.eclipse.jdt.core.dom.TypeDeclaration node) {
            ITypeBinding binding = node.resolveBinding();
            if (binding != null && binaryName.equals(binding.getBinaryName())) {
              found[0] = binding;
            }
            return true;
          }

          @Override
          public boolean visit(org.eclipse.jdt.core.dom.EnumDeclaration node) {
            ITypeBinding binding = node.resolveBinding();
            if (binding != null && binaryName.equals(binding.getBinaryName())) {
              found[0] = binding;
            }
            return true;
          }
        });
    return found[0];
  }

  private static ITypeBinding topLevel(ITypeBinding type) {
    ITypeBinding current = type.getErasure();
    while (current.getDeclaringClass() != null) {
      current = current.getDeclaringClass();
    }
    return current;
  }
}
