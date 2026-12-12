/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.core.internal;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;

import javax.lang.model.element.Modifier;
import javax.tools.DiagnosticCollector;
import javax.tools.JavaCompiler;
import javax.tools.JavaFileObject;
import javax.tools.StandardJavaFileManager;
import javax.tools.ToolProvider;

import org.jspecify.annotations.Nullable;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassVisitor;
import org.objectweb.asm.Type;

import com.macstab.glassbox.rules.ElementInfo;
import com.macstab.glassbox.rules.ElementKind;
import com.macstab.glassbox.rules.SourceLocation;
import com.sun.source.tree.AnnotatedTypeTree;
import com.sun.source.tree.AnnotationTree;
import com.sun.source.tree.ArrayTypeTree;
import com.sun.source.tree.AssignmentTree;
import com.sun.source.tree.ClassTree;
import com.sun.source.tree.CompilationUnitTree;
import com.sun.source.tree.ExpressionTree;
import com.sun.source.tree.IdentifierTree;
import com.sun.source.tree.LiteralTree;
import com.sun.source.tree.MemberSelectTree;
import com.sun.source.tree.MethodTree;
import com.sun.source.tree.ModifiersTree;
import com.sun.source.tree.ParameterizedTypeTree;
import com.sun.source.tree.Tree;
import com.sun.source.tree.TypeParameterTree;
import com.sun.source.tree.VariableTree;
import com.sun.source.util.JavacTask;
import com.sun.source.util.SourcePositions;
import com.sun.source.util.Trees;

/**
 * Finds where an element is in the source code, for the findings about it.
 *
 * <p>The file comes from the {@code SourceFile} attribute of the class file, below the package
 * directory of a source root. The line comes from parsing that file with javac, without compiling
 * it, and only for elements with a finding. A finding about an opened element is at the line of the
 * {@code @GlassBox} that opens it: its own, else that of the nearest enclosing type whose selection
 * covers it. An element no {@code @GlassBox} in the source opens is at the line of its declaration
 * after its annotations and modifiers, where javac reports declarations as well. Each file is
 * parsed at most once.
 *
 * <p>A member the source does not declare, such as an implicit constructor, is located at its type;
 * a source javac cannot parse, such as Kotlin, without line; an element whose source is not below a
 * source root, not at all.
 */
public final class SourceLocator {

  private final List<Path> roots;
  private final Function<String, byte @Nullable []> classFiles;
  private final Map<String, Optional<Path>> files = new HashMap<>();
  private final Map<Path, Optional<Unit>> units = new HashMap<>();

  /**
   * Creates a locator.
   *
   * @param roots the source directories
   * @param classFiles the class file of an internal class name, {@code null} if unknown; its {@code
   *     SourceFile} attribute names the source file
   */
  public SourceLocator(List<Path> roots, Function<String, byte @Nullable []> classFiles) {
    this.roots = List.copyOf(roots);
    this.classFiles = classFiles;
  }

  /**
   * Locates an opened element at the {@code @GlassBox} that opens it, for a finding about it; an
   * element no {@code @GlassBox} in the source opens at its declaration.
   *
   * @param element the element
   * @return the location, empty if the source is not below a source root
   */
  public Optional<SourceLocation> locate(ElementInfo element) {
    return locate(element, true);
  }

  /**
   * Locates the declaration of an element, to name it in a message.
   *
   * @param element the element
   * @return the location, empty if the source is not below a source root
   */
  public Optional<SourceLocation> locateDeclaration(ElementInfo element) {
    return locate(element, false);
  }

  private Optional<SourceLocation> locate(ElementInfo element, boolean opening) {
    if (roots.isEmpty()) {
      return Optional.empty();
    }
    Optional<Path> file =
        files.computeIfAbsent(element.ownerName().replace('.', '/'), name -> find(name, element));
    if (file.isEmpty()) {
      return Optional.empty();
    }
    long line =
        units
            .computeIfAbsent(file.get(), SourceLocator::parse)
            .map(u -> u.line(element, opening))
            .orElse(0L);
    return Optional.of(new SourceLocation(file.get().toString(), line));
  }

  private Optional<Path> find(String internalName, ElementInfo element) {
    String sourceFile = sourceFile(classFiles.apply(internalName));
    String name = sourceFile != null ? sourceFile : element.outerSimpleName() + ".java";
    String packageDir = element.packageName().replace('.', '/');
    String relative = packageDir.isEmpty() ? name : packageDir + "/" + name;
    for (Path root : roots) {
      Path candidate = root.resolve(relative).toAbsolutePath().normalize();
      if (Files.isRegularFile(candidate)) {
        return Optional.of(candidate);
      }
    }
    return Optional.empty();
  }

  private static @Nullable String sourceFile(byte @Nullable [] classFile) {
    if (classFile == null) {
      return null;
    }
    String[] found = new String[1];
    new ClassReader(classFile)
        .accept(
            new ClassVisitor(ClassScanner.API) {
              @Override
              public void visitSource(@Nullable String source, @Nullable String debug) {
                found[0] = source;
              }
            },
            ClassReader.SKIP_CODE | ClassReader.SKIP_FRAMES);
    return found[0];
  }

  /** Parses a Java source; empty for other languages, without a JDK compiler or on errors. */
  private static Optional<Unit> parse(Path file) {
    JavaCompiler compiler = ToolProvider.getSystemJavaCompiler();
    if (!file.getFileName().toString().endsWith(".java") || compiler == null) {
      return Optional.empty();
    }
    DiagnosticCollector<JavaFileObject> ignored = new DiagnosticCollector<>();
    try (StandardJavaFileManager fileManager =
        compiler.getStandardFileManager(ignored, null, StandardCharsets.UTF_8)) {
      JavacTask task =
          (JavacTask)
              compiler.getTask(
                  null,
                  fileManager,
                  ignored,
                  List.of("-proc:none"),
                  null,
                  fileManager.getJavaFileObjectsFromPaths(List.of(file)));
      for (CompilationUnitTree unit : task.parse()) {
        return Optional.of(
            new Unit(
                unit,
                Trees.instance(task).getSourcePositions(),
                unit.getSourceFile().getCharContent(true)));
      }
      return Optional.empty();
    } catch (IOException e) {
      return Optional.empty();
    }
  }

  /** One parsed source file. */
  private record Unit(CompilationUnitTree unit, SourcePositions positions, CharSequence text) {

    /**
     * The line of the {@code @GlassBox} that opens an element if {@code opening}, else of its
     * declaration, or of the innermost type of it that the file has.
     */
    long line(ElementInfo element, boolean opening) {
      String packageName = element.packageName();
      String names =
          packageName.isEmpty()
              ? element.ownerName()
              : element.ownerName().substring(packageName.length() + 1);
      String[] simpleNames = names.split("\\$");
      List<ClassTree> types = new ArrayList<>();
      List<? extends Tree> scope = unit.getTypeDecls();
      for (String simpleName : simpleNames) {
        ClassTree found = null;
        for (Tree tree : scope) {
          if (tree instanceof ClassTree type && type.getSimpleName().contentEquals(simpleName)) {
            found = type;
            break;
          }
        }
        if (found == null) {
          break;
        }
        types.add(found);
        scope = found.getMembers();
      }
      if (types.isEmpty()) {
        return 0;
      }
      ClassTree type = types.get(types.size() - 1);
      boolean complete = types.size() == simpleNames.length;
      Tree member = complete && !element.kind().isType() ? member(type, types, element) : null;
      Tree declared = member != null ? member : type;
      if (opening && (member != null || (complete && element.kind().isType()))) {
        long opened = openingLine(declared, types, element.kind());
        if (opened > 0) {
          return opened;
        }
      }
      return declarationLine(declared);
    }

    /** The line of the {@code @GlassBox} of the declaration, else of the type that selects it. */
    private long openingLine(Tree declared, List<ClassTree> types, ElementKind kind) {
      AnnotationTree own = glassBox(modifiers(declared));
      if (own != null) {
        return startLine(own);
      }
      // A selection is not recursive: it opens the declared members and the direct nested types of
      // its own type only. The innermost type is the declaration itself when the element is a type.
      int owner = types.size() - (kind.isType() ? 2 : 1);
      if (owner >= 0) {
        AnnotationTree selecting = glassBox(types.get(owner).getModifiers());
        if (selecting != null && selects(selecting, kind)) {
          return startLine(selecting);
        }
      }
      return 0;
    }

    private long startLine(Tree tree) {
      return unit.getLineMap().getLineNumber(positions.getStartPosition(unit, tree));
    }

    private static @Nullable AnnotationTree glassBox(ModifiersTree modifiers) {
      for (AnnotationTree annotation : modifiers.getAnnotations()) {
        String name = annotation.getAnnotationType().toString();
        if (name.equals("GlassBox") || name.equals("com.macstab.glassbox.GlassBox")) {
          return annotation;
        }
      }
      return null;
    }

    /** Whether the selection of a {@code @GlassBox} covers the kind, by its literal flags. */
    private static boolean selects(AnnotationTree annotation, ElementKind kind) {
      String flag =
          switch (kind) {
            case FIELD -> "fields";
            case METHOD -> "methods";
            case CONSTRUCTOR -> "constructors";
            default -> "types";
          };
      for (ExpressionTree argument : annotation.getArguments()) {
        if (argument instanceof AssignmentTree assignment
            && assignment.getExpression() instanceof LiteralTree literal
            && Boolean.TRUE.equals(literal.getValue())) {
          String name = assignment.getVariable().toString();
          if (name.equals("all") || name.equals(flag)) {
            return true;
          }
        }
      }
      return false;
    }

    private static ModifiersTree modifiers(Tree declaration) {
      return declaration instanceof ClassTree type
          ? type.getModifiers()
          : declaration instanceof MethodTree method
              ? method.getModifiers()
              : ((VariableTree) declaration).getModifiers();
    }

    private @Nullable Tree member(ClassTree type, List<ClassTree> types, ElementInfo element) {
      if (element.kind() == ElementKind.FIELD) {
        for (Tree tree : type.getMembers()) {
          if (tree instanceof VariableTree field && field.getName().contentEquals(element.name())) {
            return field;
          }
        }
        return null;
      }
      List<MethodTree> named = new ArrayList<>();
      for (Tree tree : type.getMembers()) {
        if (tree instanceof MethodTree method && method.getName().contentEquals(element.name())) {
          named.add(method);
        }
      }
      Type[] parameters = Type.getArgumentTypes(element.descriptor());
      // The exact descriptor of every overload first: `put(T)` erases to `put(Object)` and must not
      // take `put(String)` from the overload that names String.
      for (boolean typeVariables : new boolean[] {false, true}) {
        for (MethodTree method : named) {
          if (matches(method, types, parameters, 0, typeVariables)) {
            return method;
          }
        }
      }
      if (element.kind() == ElementKind.CONSTRUCTOR) {
        // A constructor's class file has leading parameters the source does not declare: the outer
        // instance of an inner class, the name and ordinal of an enum constant. A record's
        // canonical constructor has none; it is the compact one if there is one, else implicit.
        int implicit = implicitParameters(types);
        for (MethodTree method : named) {
          if (implicit > 0
              && parameters.length - method.getParameters().size() == implicit
              && matches(method, types, parameters, implicit, true)) {
            return method;
          }
          if (type.getKind() == Tree.Kind.RECORD && isCompact(method)) {
            return method;
          }
        }
      }
      return null;
    }

    /** How many leading parameters the compiler adds to a constructor of the innermost type. */
    private static int implicitParameters(List<ClassTree> types) {
      ClassTree type = types.get(types.size() - 1);
      if (type.getKind() == Tree.Kind.ENUM) {
        return 2;
      }
      if (type.getKind() != Tree.Kind.CLASS
          || types.size() < 2
          || type.getModifiers().getFlags().contains(Modifier.STATIC)) {
        return 0;
      }
      // A class nested in an interface is implicitly static.
      Tree.Kind outer = types.get(types.size() - 2).getKind();
      return outer == Tree.Kind.INTERFACE || outer == Tree.Kind.ANNOTATION_TYPE ? 0 : 1;
    }

    /**
     * Whether a record's constructor is the compact one: {@code Name { ... }}, no parameter list.
     */
    private boolean isCompact(MethodTree method) {
      if (!method.getParameters().isEmpty()) {
        return false;
      }
      int position =
          (int)
              Math.max(
                  positions.getStartPosition(unit, method),
                  positions.getEndPosition(unit, method.getModifiers()));
      while (position < text.length() && Character.isWhitespace(text.charAt(position))) {
        position++;
      }
      while (position < text.length() && Character.isJavaIdentifierPart(text.charAt(position))) {
        position++;
      }
      while (position < text.length() && Character.isWhitespace(text.charAt(position))) {
        position++;
      }
      return position < text.length() && text.charAt(position) == '{';
    }

    private static boolean matches(
        MethodTree method,
        List<ClassTree> types,
        Type[] parameters,
        int offset,
        boolean typeVariablesMatchAnything) {
      List<? extends VariableTree> declared = method.getParameters();
      if (declared.size() != parameters.length - offset) {
        return false;
      }
      Set<String> typeVariables = new HashSet<>();
      method.getTypeParameters().forEach(p -> typeVariables.add(p.getName().toString()));
      for (ClassTree type : types) {
        for (TypeParameterTree parameter : type.getTypeParameters()) {
          typeVariables.add(parameter.getName().toString());
        }
      }
      for (int i = 0; i < declared.size(); i++) {
        String source = simpleName(declared.get(i).getType());
        String binary = parameters[offset + i].getClassName();
        String erased =
            binary.substring(Math.max(binary.lastIndexOf('.'), binary.lastIndexOf('$')) + 1);
        // A type variable is erased to its bound, which the source does not name here.
        String base = source.replace("[]", "");
        if (!source.equals(erased)
            && !(typeVariablesMatchAnything && typeVariables.contains(base))) {
          return false;
        }
      }
      return true;
    }

    /** The simple name of a type as written, with {@code []} per dimension; varargs are arrays. */
    private static String simpleName(Tree type) {
      if (type instanceof ArrayTypeTree array) {
        return simpleName(array.getType()) + "[]";
      }
      if (type instanceof ParameterizedTypeTree parameterized) {
        return simpleName(parameterized.getType());
      }
      if (type instanceof AnnotatedTypeTree annotated) {
        return simpleName(annotated.getUnderlyingType());
      }
      if (type instanceof MemberSelectTree select) {
        return select.getIdentifier().toString();
      }
      if (type instanceof IdentifierTree identifier) {
        return identifier.getName().toString();
      }
      return type.toString();
    }

    /** The line of the first token after the annotations and modifiers of a declaration. */
    private long declarationLine(Tree declaration) {
      ModifiersTree modifiers = modifiers(declaration);
      long position =
          Math.max(
              positions.getStartPosition(unit, declaration),
              positions.getEndPosition(unit, modifiers));
      while (position < text.length() && Character.isWhitespace(text.charAt((int) position))) {
        position++;
      }
      return unit.getLineMap().getLineNumber(position);
    }
  }
}
