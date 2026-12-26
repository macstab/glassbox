/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.javac;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Deque;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import javax.tools.DiagnosticCollector;
import javax.tools.JavaCompiler;
import javax.tools.JavaFileObject;
import javax.tools.StandardJavaFileManager;
import javax.tools.StandardLocation;
import javax.tools.ToolProvider;

import org.jspecify.annotations.Nullable;

import com.macstab.glassbox.rules.Declaration;
import com.sun.source.tree.AnnotatedTypeTree;
import com.sun.source.tree.AnnotationTree;
import com.sun.source.tree.AssignmentTree;
import com.sun.source.tree.ClassTree;
import com.sun.source.tree.CompilationUnitTree;
import com.sun.source.tree.ExpressionTree;
import com.sun.source.tree.IdentifierTree;
import com.sun.source.tree.ImportTree;
import com.sun.source.tree.LineMap;
import com.sun.source.tree.LiteralTree;
import com.sun.source.tree.MemberSelectTree;
import com.sun.source.tree.ModifiersTree;
import com.sun.source.tree.NewArrayTree;
import com.sun.source.tree.ParameterizedTypeTree;
import com.sun.source.tree.Tree;
import com.sun.source.tree.VariableTree;
import com.sun.source.util.JavacTask;
import com.sun.source.util.SourcePositions;
import com.sun.source.util.TreeScanner;
import com.sun.source.util.Trees;

/**
 * Collects every {@code @GlassBoxFor} of a set of test sources before they are compiled.
 *
 * <p>The sources are only parsed, not compiled: the classes to open must be prepared before the
 * test compilation starts. Type names are resolved like javac does it, as far as possible without
 * type checking: member types of the classes around the declaration, also those inherited from a
 * library class they directly extend or implement, top-level types of the same file, single-type
 * imports, static imports of member types, the same package, on-demand imports (also static),
 * {@code java.lang} and fully qualified names, each checked against the classpath. Java 25 module
 * imports ({@code import module}) are not resolved: a type that is only visible through one is
 * skipped, and the javac plugin names that as the cause.
 *
 * <p>The scan never reports errors. Declarations it cannot read, for example with a non-literal
 * attribute value, an unresolvable or ambiguous type name or {@code var}, are skipped; the javac
 * plugin reports them at the source line.
 */
public final class DeclarationScanner {

  private static final String PACKAGE = "com.macstab.glassbox.api";
  private static final String SIMPLE_NAME = "GlassBoxFor";

  /** Attributes whose values are enum constants; all others must be literals. */
  private static final Set<String> ENUM_ATTRIBUTES =
      Set.of("visibility", "allow", "deny", "accept");

  private DeclarationScanner() {}

  /**
   * Scans source files, read as UTF-8 and parsed at the newest source level of the running
   * compiler.
   *
   * @param sourceRoots the source directories; the files are given relative to them in the result
   * @param sources the {@code .java} files to scan, below the source roots
   * @param classpath directories and jars used to resolve type names
   * @return the declarations, ordered by source file and line
   */
  public static List<Declaration> scan(
      List<Path> sourceRoots, List<Path> sources, List<Path> classpath) {
    return scan(sourceRoots, sources, classpath, StandardCharsets.UTF_8, null);
  }

  /**
   * Scans source files the way the build compiles them: in their encoding, and at their source
   * level, which decides what is a valid name ({@code var}, {@code record}, {@code yield}) in old
   * code.
   *
   * @param sourceRoots the source directories; the files are given relative to them in the result
   * @param sources the {@code .java} files to scan, below the source roots
   * @param classpath directories and jars used to resolve type names
   * @param encoding the encoding of the source files
   * @param sourceLevel the Java feature version the sources are written for, or {@code null} for
   *     the newest one the running compiler parses; a level it does not support, newer or no longer
   *     supported, is ignored, the newest one is then used too
   * @return the declarations, ordered by source file and line
   */
  public static List<Declaration> scan(
      List<Path> sourceRoots,
      List<Path> sources,
      List<Path> classpath,
      Charset encoding,
      @Nullable Integer sourceLevel) {
    if (sources.isEmpty()) {
      return List.of();
    }
    JavaCompiler compiler = ToolProvider.getSystemJavaCompiler();
    DiagnosticCollector<JavaFileObject> ignored = new DiagnosticCollector<>();
    try (StandardJavaFileManager fileManager =
        compiler.getStandardFileManager(ignored, null, encoding)) {
      // The task only resolves JDK types; the build tool's own class path is not the tests'.
      fileManager.setLocation(StandardLocation.CLASS_PATH, List.of());
      List<Path> sorted = sources.stream().sorted().toList();
      JavacTask task = parseTask(compiler, fileManager, ignored, sorted, sourceLevel);
      List<CompilationUnitTree> units = parse(task);
      if (units.isEmpty()) {
        // javac parses no file only when it rejects an option, and the source level is the only
        // one that varies (a level it no longer supports): parse as it does, instead of finding
        // nothing.
        task = parseTask(compiler, fileManager, new DiagnosticCollector<>(), sorted, null);
        units = parse(task);
      }
      ClassLookup lookup = new ClassLookup(classpath, task.getElements());
      // Types declared in the scanned sources resolve like classes on the classpath.
      for (CompilationUnitTree unit : units) {
        lookup.addSourceTypes(declaredTypes(unit));
      }
      SourcePositions positions = Trees.instance(task).getSourcePositions();
      List<Declaration> result = new ArrayList<>();
      for (CompilationUnitTree unit : units) {
        String source = relative(sourceRoots, Path.of(unit.getSourceFile().toUri()));
        new UnitScanner(unit, lookup, positions, source, result).scan(unit, null);
      }
      result.sort(
          Comparator.comparing(Declaration::source)
              .thenComparingLong(Declaration::line)
              .thenComparing(Declaration::type));
      return result;
    } catch (IOException e) {
      throw new UncheckedIOException("GlassBox: cannot scan the test sources", e);
    }
  }

  /**
   * Reads the attribute values as the rules expect them: literals, lists of literals, a class
   * literal's written name and enum constants by name; {@code null} if one of them is not a
   * literal.
   */
  static @Nullable Map<String, Object> attributes(AnnotationTree annotation) {
    Map<String, Object> values = new LinkedHashMap<>();
    for (ExpressionTree argument : annotation.getArguments()) {
      if (!(argument instanceof AssignmentTree assignment)) {
        return null;
      }
      String name = assignment.getVariable().toString();
      Object value = value(name, assignment.getExpression());
      if (value == null) {
        return null;
      }
      values.put(name, value);
    }
    return values;
  }

  private static @Nullable Object value(String attribute, ExpressionTree expression) {
    if (expression instanceof NewArrayTree array) {
      if (array.getInitializers() == null) {
        return null;
      }
      List<String> items = new ArrayList<>();
      for (ExpressionTree item : array.getInitializers()) {
        Object value = value(attribute, item);
        if (!(value instanceof String text)) {
          return null;
        }
        items.add(text);
      }
      return items;
    }
    if (expression instanceof LiteralTree literal) {
      Object value = literal.getValue();
      return value instanceof String || value instanceof Boolean ? value : null;
    }
    if (attribute.equals("type")
        && expression instanceof MemberSelectTree select
        && select.getIdentifier().contentEquals("class")) {
      return select.getExpression().toString();
    }
    // Enum constants such as Visibility.PACKAGE, Access.READ or a static import.
    if (!ENUM_ATTRIBUTES.contains(attribute)) {
      return null;
    }
    if (expression instanceof MemberSelectTree select) {
      return select.getIdentifier().toString();
    }
    if (expression instanceof IdentifierTree identifier) {
      return identifier.getName().toString();
    }
    return null;
  }

  private static List<CompilationUnitTree> parse(JavacTask task) throws IOException {
    List<CompilationUnitTree> units = new ArrayList<>();
    for (CompilationUnitTree unit : task.parse()) {
      units.add(unit);
    }
    return units;
  }

  private static JavacTask parseTask(
      JavaCompiler compiler,
      StandardJavaFileManager fileManager,
      DiagnosticCollector<JavaFileObject> diagnostics,
      List<Path> sources,
      @Nullable Integer sourceLevel) {
    Iterable<? extends JavaFileObject> files = fileManager.getJavaFileObjectsFromPaths(sources);
    if (sourceLevel != null) {
      try {
        return (JavacTask)
            compiler.getTask(
                null,
                fileManager,
                diagnostics,
                List.of("-proc:none", "-source", String.valueOf(sourceLevel)),
                null,
                files);
      } catch (IllegalArgumentException unsupportedLevel) {
        // A level the running compiler does not know (newer, or long gone): parse as it does.
      }
    }
    return (JavacTask)
        compiler.getTask(null, fileManager, diagnostics, List.of("-proc:none"), null, files);
  }

  private static String relative(List<Path> roots, Path file) {
    Path absolute = file.toAbsolutePath().normalize();
    for (Path root : roots) {
      Path normalized = root.toAbsolutePath().normalize();
      if (absolute.startsWith(normalized)) {
        return normalized.relativize(absolute).toString().replace('\\', '/');
      }
    }
    return absolute.getFileName().toString();
  }

  private static Set<String> declaredTypes(CompilationUnitTree unit) {
    Set<String> names = new LinkedHashSet<>();
    String prefix = unit.getPackageName() == null ? "" : unit.getPackageName() + ".";
    for (Tree type : unit.getTypeDecls()) {
      if (type instanceof ClassTree declaration) {
        collect(declaration, prefix + declaration.getSimpleName(), names);
      }
    }
    return names;
  }

  private static void collect(ClassTree declaration, String binaryName, Set<String> names) {
    names.add(binaryName);
    for (Tree member : declaration.getMembers()) {
      if (member instanceof ClassTree nested) {
        collect(nested, binaryName + "$" + nested.getSimpleName(), names);
      }
    }
  }

  /** Scans one file and resolves names against its package and imports. */
  private static final class UnitScanner extends TreeScanner<Void, Void> {
    private final CompilationUnitTree unit;
    private final ClassLookup lookup;
    private final SourcePositions positions;
    private final String source;
    private final List<Declaration> result;
    private final String packageName;
    private final Map<String, String> singleImports = new LinkedHashMap<>();
    private final List<String> onDemandImports = new ArrayList<>();

    /** Static single imports: the simple name and the type it is a member of. */
    private final Map<String, String> staticImports = new LinkedHashMap<>();

    /** The enclosing named classes, innermost first; local and anonymous classes are skipped. */
    private final Deque<Scope> classes = new ArrayDeque<>();

    /** Simple names of the top-level types of this file: test types, never opened. */
    private final Set<String> topLevelTypes = new LinkedHashSet<>();

    /** The resolved library supertypes a class directly extends or implements. */
    private final Map<ClassTree, List<String>> supertypes = new IdentityHashMap<>();

    UnitScanner(
        CompilationUnitTree unit,
        ClassLookup lookup,
        SourcePositions positions,
        String source,
        List<Declaration> result) {
      this.unit = unit;
      this.lookup = lookup;
      this.positions = positions;
      this.source = source;
      this.result = result;
      this.packageName = unit.getPackageName() == null ? "" : unit.getPackageName().toString();
      for (ImportTree imported : unit.getImports()) {
        String name = imported.getQualifiedIdentifier().toString();
        String simple = name.substring(name.lastIndexOf('.') + 1);
        if (name.endsWith(".*")) {
          // A static import on demand also imports the member types, like a type's own
          // import on demand.
          onDemandImports.add(name.substring(0, name.length() - 2));
        } else if (imported.isStatic()) {
          staticImports.put(simple, name.substring(0, name.lastIndexOf('.')));
        } else {
          singleImports.put(simple, name);
        }
      }
      for (Tree type : unit.getTypeDecls()) {
        if (type instanceof ClassTree declaration) {
          topLevelTypes.add(declaration.getSimpleName().toString());
        }
      }
    }

    @Override
    public Void visitClass(ClassTree tree, Void unused) {
      String name = className(tree);
      if (name != null) {
        classes.push(new Scope(name, tree));
      }
      try {
        typeDeclarations(tree);
        return super.visitClass(tree, unused);
      } finally {
        if (name != null) {
          classes.pop();
        }
      }
    }

    @Override
    public Void visitVariable(VariableTree tree, Void unused) {
      for (AnnotationTree annotation : annotations(tree.getModifiers())) {
        String type = typeOf(tree.getType(), List.copyOf(classes));
        if (type != null && !classes.isEmpty()) {
          Map<String, Object> attributes = attributes(annotation);
          if (attributes != null) {
            attributes.remove("type");
            attributes.remove("typeName");
            add(type, attributes, annotation);
          }
        }
      }
      return super.visitVariable(tree, unused);
    }

    private void typeDeclarations(ClassTree tree) {
      for (AnnotationTree annotation : annotations(tree.getModifiers())) {
        Map<String, Object> attributes = attributes(annotation);
        if (attributes == null || classes.isEmpty()) {
          continue;
        }
        Object type = attributes.remove("type");
        Object typeName = attributes.remove("typeName");
        String target = null;
        if (typeName instanceof String binary && !binary.isBlank()) {
          target = binary;
        } else if (type instanceof String name && !name.equals("void")) {
          target = resolve(name, List.copyOf(classes));
        }
        if (target != null) {
          add(target, attributes, annotation);
        }
      }
    }

    private void add(String type, Map<String, Object> attributes, AnnotationTree annotation) {
      if (lookup.isSourceType(type)) {
        // A test type is no class to open, however it was named, imported or written.
        return;
      }
      LineMap lines = unit.getLineMap();
      long line = lines.getLineNumber(positions.getStartPosition(unit, annotation));
      result.add(new Declaration(classes.peek().binaryName(), type, attributes, source, line));
    }

    /** The binary name of a top-level or member class; {@code null} for local and anonymous. */
    private @Nullable String className(ClassTree tree) {
      if (tree.getSimpleName().isEmpty()) {
        return null;
      }
      if (classes.isEmpty()) {
        boolean topLevel = unit.getTypeDecls().contains(tree);
        return topLevel
            ? (packageName.isEmpty() ? "" : packageName + ".") + tree.getSimpleName()
            : null;
      }
      return isMember(tree) ? classes.peek().binaryName() + "$" + tree.getSimpleName() : null;
    }

    private boolean isMember(ClassTree tree) {
      return lookup.isSourceType(classes.peek().binaryName() + "$" + tree.getSimpleName());
    }

    /**
     * The annotations on a declaration that are {@code @GlassBoxFor}, also inside the container.
     */
    private List<AnnotationTree> annotations(ModifiersTree modifiers) {
      List<AnnotationTree> found = new ArrayList<>();
      for (AnnotationTree annotation : modifiers.getAnnotations()) {
        String name = annotation.getAnnotationType().toString();
        if (isGlassBoxFor(name)) {
          found.add(annotation);
        } else if (isContainer(name)) {
          for (ExpressionTree argument : annotation.getArguments()) {
            ExpressionTree value =
                argument instanceof AssignmentTree assignment
                    ? assignment.getExpression()
                    : argument;
            List<? extends ExpressionTree> items =
                value instanceof NewArrayTree array && array.getInitializers() != null
                    ? array.getInitializers()
                    : List.of(value);
            for (ExpressionTree item : items) {
              if (item instanceof AnnotationTree nested
                  && isGlassBoxFor(nested.getAnnotationType().toString())) {
                found.add(nested);
              }
            }
          }
        }
      }
      return found;
    }

    private boolean isGlassBoxFor(String name) {
      if (name.equals(PACKAGE + "." + SIMPLE_NAME)) {
        return true;
      }
      return name.equals(SIMPLE_NAME)
          && ((PACKAGE + "." + SIMPLE_NAME).equals(singleImports.get(SIMPLE_NAME))
              || onDemandImports.contains(PACKAGE));
    }

    private boolean isContainer(String name) {
      return name.equals(PACKAGE + "." + SIMPLE_NAME + ".List")
          || (name.equals(SIMPLE_NAME + ".List") && isGlassBoxFor(SIMPLE_NAME));
    }

    /**
     * The binary name of a written type; {@code null} if it cannot be opened.
     *
     * @param scopes the classes around the type, innermost first
     */
    private @Nullable String typeOf(@Nullable Tree type, List<Scope> scopes) {
      Tree current = type;
      while (true) {
        if (current instanceof ParameterizedTypeTree parameterized) {
          current = parameterized.getType();
        } else if (current instanceof AnnotatedTypeTree annotated) {
          current = annotated.getUnderlyingType();
        } else {
          break;
        }
      }
      if (current instanceof IdentifierTree || current instanceof MemberSelectTree) {
        String name = current.toString();
        return name.equals("var") ? null : resolve(name, scopes);
      }
      return null;
    }

    /**
     * Resolves a simple or qualified source name to a binary name, or {@code null}. A member type
     * of a class around the name hides everything else, as in javac.
     *
     * @param scopes the classes around the name, innermost first
     */
    private @Nullable String resolve(String name, List<Scope> scopes) {
      int dot = name.indexOf('.');
      String first = dot < 0 ? name : name.substring(0, dot);
      String rest = dot < 0 ? "" : name.substring(dot).replace('.', '$');
      for (int i = 0; i < scopes.size(); i++) {
        Scope scope = scopes.get(i);
        if (lookup.isSourceType(scope.binaryName() + "$" + first)) {
          return null;
        }
        for (String supertype : supertypes(scope.tree(), scopes.subList(i + 1, scopes.size()))) {
          String member = supertype + "$" + first;
          if (lookup.exists(member)) {
            return lookup.isSourceType(member) ? null : existing(member + rest);
          }
        }
      }
      if (topLevelTypes.contains(first)) {
        return null;
      }
      String imported = singleImports.get(first);
      if (imported != null) {
        String base = lookup.binaryName(imported);
        return base == null ? null : existing(base + rest);
      }
      String staticOwner = staticImports.get(first);
      if (staticOwner != null) {
        String owner = lookup.binaryName(staticOwner);
        if (owner != null && lookup.exists(owner + "$" + first)) {
          return existing(owner + "$" + first + rest);
        }
      }
      String samePackage = (packageName.isEmpty() ? "" : packageName + ".") + first;
      if (lookup.isSourceType(samePackage)) {
        return null;
      }
      if (lookup.exists(samePackage)) {
        return existing(samePackage + rest);
      }
      Set<String> candidates = new LinkedHashSet<>();
      for (String onDemand : onDemandImports) {
        String candidate = onDemand + "." + first;
        if (lookup.exists(candidate)) {
          candidates.add(candidate);
        } else {
          String nested = lookup.binaryName(onDemand);
          if (nested != null && lookup.exists(nested + "$" + first)) {
            candidates.add(nested + "$" + first);
          }
        }
      }
      if (candidates.size() > 1) {
        return null;
      }
      if (candidates.size() == 1) {
        return existing(candidates.iterator().next() + rest);
      }
      if (lookup.exists("java.lang." + first)) {
        return existing("java.lang." + first + rest);
      }
      String qualified = lookup.binaryName(name);
      return qualified == null || lookup.isSourceType(qualified) ? null : qualified;
    }

    /**
     * The types a class directly extends or implements, whose member types it inherits. They are
     * resolved where javac resolves them, in the classes around the class. Their own supertypes are
     * not followed; what a class inherits from further up is left to the javac plugin.
     */
    private List<String> supertypes(ClassTree tree, List<Scope> outer) {
      List<String> known = supertypes.get(tree);
      if (known == null) {
        List<Tree> written = new ArrayList<>();
        if (tree.getExtendsClause() != null) {
          written.add(tree.getExtendsClause());
        }
        written.addAll(tree.getImplementsClause());
        known = new ArrayList<>();
        for (Tree supertype : written) {
          String resolved = typeOf(supertype, outer);
          if (resolved != null) {
            known.add(resolved);
          }
        }
        supertypes.put(tree, known);
      }
      return known;
    }

    private @Nullable String existing(String binaryName) {
      return lookup.exists(binaryName) ? binaryName : null;
    }
  }

  /** A named class around a declaration: its binary name and its declaration. */
  private record Scope(String binaryName, ClassTree tree) {}
}
