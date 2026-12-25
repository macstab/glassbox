/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.netbeans.hints;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Predicate;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import javax.swing.text.BadLocationException;
import javax.swing.text.StyledDocument;

import org.eclipse.jdt.core.JavaCore;
import org.eclipse.jdt.core.dom.AST;
import org.eclipse.jdt.core.dom.ASTParser;
import org.eclipse.jdt.core.dom.ASTVisitor;
import org.eclipse.jdt.core.dom.CompilationUnit;
import org.eclipse.jdt.core.dom.ITypeBinding;
import org.eclipse.jdt.core.dom.TypeLiteral;
import org.eclipse.jface.text.Document;
import org.jspecify.annotations.Nullable;
import org.netbeans.api.java.classpath.ClassPath;
import org.netbeans.api.java.queries.SourceForBinaryQuery;
import org.netbeans.api.java.queries.SourceLevelQuery;
import org.netbeans.api.project.FileOwnerQuery;
import org.netbeans.api.project.Project;
import org.netbeans.api.queries.FileEncodingQuery;
import org.netbeans.spi.java.classpath.support.ClassPathSupport;
import org.openide.cookies.EditorCookie;
import org.openide.filesystems.FileObject;
import org.openide.filesystems.FileUtil;
import org.openide.loaders.DataObject;
import org.openide.loaders.DataObjectNotFoundException;

import com.macstab.glassbox.jdt.fixes.GlassBoxFixes;
import com.macstab.glassbox.jdt.fixes.Openers;
import com.macstab.glassbox.jdt.fixes.Session;
import com.macstab.glassbox.rules.Policy;
import com.macstab.glassbox.rules.PolicyFiles;

/**
 * Runs the Eclipse compiler ({@code glassbox-jdt-fixes}, the same engine as the Eclipse and VS Code
 * plugins) outside Eclipse: the classpath and sourcepath come from the NetBeans {@link ClassPath}
 * of the file the hint fires on, instead of an {@code IJavaProject}.
 */
final class StandaloneProject implements GlassBoxFixes.Project {

  private static final Pattern PACKAGE =
      Pattern.compile("^\\s*package\\s+([\\w.\\s]+?)\\s*;", Pattern.MULTILINE);

  /** For tests: how many times the file that declares an opened type was actually parsed. */
  static int declaringFileParses;

  private record DeclaringParse(String text, CompilationUnit unit) {}

  private final ClassPath sourcePath;
  private final Set<FileObject> siblingRoots;
  private final String[] classpathEntries;
  private final String[] sourcepathEntries;
  private final Map<String, DeclaringParse> declaringParses;
  private final Map<String, Session> sessions = new HashMap<>();
  private final Map<CompilationUnit, FileObject> unitFiles = new IdentityHashMap<>();
  private final Map<CompilationUnit, String> unitSources = new IdentityHashMap<>();
  private final Predicate<FileObject> usesGlassBox;
  private @Nullable Policy policy;

  /**
   * Builds the environment (classpath, sourcepath) from the classpath of a file in the project.
   *
   * @param anchor a file of the project, usually the one the hint fires on
   */
  StandaloneProject(FileObject anchor) {
    this(sourcePathOf(anchor), ClassPath.getClassPath(anchor, ClassPath.COMPILE));
  }

  /**
   * Builds the environment from explicit classpaths, without needing a registered {@code
   * ClassPathProvider} (used directly by tests, with {@code ClassPathSupport.createClassPath}).
   *
   * @param sourcePath the source roots
   * @param compilePath the compile (library) roots
   */
  StandaloneProject(@Nullable ClassPath sourcePath, @Nullable ClassPath compilePath) {
    this(sourcePath, compilePath, GlassBoxProject::uses);
  }

  /**
   * The same, with the decision whether a sibling module uses GlassBox given by the caller.
   *
   * @param sourcePath the source roots
   * @param compilePath the compile (library) roots
   * @param usesGlassBox whether the module of a file uses GlassBox (see {@link GlassBoxProject})
   */
  StandaloneProject(
      @Nullable ClassPath sourcePath,
      @Nullable ClassPath compilePath,
      Predicate<FileObject> usesGlassBox) {
    this.usesGlassBox = usesGlassBox;
    this.siblingRoots = siblingSourceRoots(sourcePath, compilePath);
    this.sourcePath = withRoots(sourcePath, siblingRoots);
    this.classpathEntries = toFilePaths(compilePath);
    this.sourcepathEntries = toSourcepathEntries(this.sourcePath);
    this.declaringParses = new ConcurrentHashMap<>();
  }

  /**
   * The source path of a file: the roots of its own SOURCE classpath plus every Java source group
   * of its project. For a test file of a Maven or Gradle project the SOURCE classpath holds only
   * the test roots, and the project's main classes come as compiled output on COMPILE; without the
   * main roots the compiler binds them from those classes and they count as library code.
   */
  private static @Nullable ClassPath sourcePathOf(FileObject anchor) {
    Project owner = FileOwnerQuery.getOwner(anchor);
    return sourcePathOf(
        ClassPath.getClassPath(anchor, ClassPath.SOURCE),
        owner == null ? List.of() : ReflectionUsageSearch.sourceRoots(owner));
  }

  static @Nullable ClassPath sourcePathOf(@Nullable ClassPath own, List<FileObject> projectRoots) {
    if (projectRoots.isEmpty()) {
      return own;
    }
    Set<FileObject> roots = new LinkedHashSet<>();
    if (own != null) {
      roots.addAll(List.of(own.getRoots()));
    }
    roots.addAll(projectRoots);
    return ClassPathSupport.createClassPath(roots.toArray(FileObject[]::new));
  }

  /**
   * The source roots of the sibling modules this one compiles against: Maven and Gradle give a
   * module the compiled output of a sibling ({@code target/classes}) on COMPILE, and the sources of
   * a binary root are asked from {@link SourceForBinaryQuery}. Only folders count: a library's
   * attached source archive is not something to edit. A root the module's own source path has
   * already is not a sibling's.
   */
  private static Set<FileObject> siblingSourceRoots(
      @Nullable ClassPath own, @Nullable ClassPath compilePath) {
    Set<FileObject> siblings = new LinkedHashSet<>();
    if (compilePath == null) {
      return siblings;
    }
    Set<FileObject> ownRoots = own == null ? Set.of() : Set.of(own.getRoots());
    for (FileObject binary : compilePath.getRoots()) {
      if (FileUtil.toFile(binary) == null) {
        continue;
      }
      for (FileObject root : SourceForBinaryQuery.findSourceRoots2(binary.toURL()).getRoots()) {
        if (FileUtil.toFile(root) != null && !ownRoots.contains(root)) {
          siblings.add(root);
        }
      }
    }
    return siblings;
  }

  private static @Nullable ClassPath withRoots(@Nullable ClassPath own, Set<FileObject> siblings) {
    return siblings.isEmpty() ? own : sourcePathOf(own, List.copyOf(siblings));
  }

  private StandaloneProject(StandaloneProject origin) {
    this.usesGlassBox = origin.usesGlassBox;
    this.siblingRoots = origin.siblingRoots;
    this.sourcePath = origin.sourcePath;
    this.classpathEntries = origin.classpathEntries;
    this.sourcepathEntries = origin.sourcepathEntries;
    this.declaringParses = origin.declaringParses;
    this.unitFiles.putAll(origin.unitFiles);
    this.unitSources.putAll(origin.unitSources);
    this.policy = origin.policy;
  }

  private static String[] toFilePaths(@Nullable ClassPath classPath) {
    if (classPath == null) {
      return new String[0];
    }
    List<String> paths = new ArrayList<>();
    for (FileObject root : classPath.getRoots()) {
      File file = FileUtil.toFile(root);
      if (file == null) {
        FileObject archive = FileUtil.getArchiveFile(root);
        file = archive == null ? null : FileUtil.toFile(archive);
      }
      if (file != null) {
        paths.add(file.getAbsolutePath());
      }
    }
    return paths.toArray(new String[0]);
  }

  /**
   * ECJ's sourcepath entries must each be a package root; a real project registers one root per
   * source set ({@code src/main/java}, {@code src/test/java}, …), but a test harness that keeps
   * every file under one physical root does not. So each root that itself contains conventional
   * {@code src/main(/java)} or {@code src/test(/java)} subdirectories contributes those too.
   */
  private static String[] toSourcepathEntries(@Nullable ClassPath classPath) {
    List<String> paths = new ArrayList<>(List.of(toFilePaths(classPath)));
    for (String path : List.copyOf(paths)) {
      for (String conventional :
          List.of("src/main", "src/main/java", "src/test", "src/test/java")) {
        File sub = new File(path, conventional);
        if (sub.isDirectory()) {
          paths.add(sub.getAbsolutePath());
        }
      }
    }
    return paths.toArray(new String[0]);
  }

  /**
   * Parses source text standalone, with bindings resolved against this project's environment (the
   * running JVM supplies the boot classpath, as {@code Workspace} does for the tests of {@code
   * glassbox-jdt-fixes}), at the newest Java level the compiler supports.
   *
   * @param source the source text
   * @param unitName a name ending in {@code .java}, for diagnostics
   * @return the parsed unit
   */
  CompilationUnit parse(String source, String unitName) {
    return parse(source, unitName, complianceOf(null));
  }

  /**
   * Parses a project file at the source level NetBeans knows for it, so that syntax newer than the
   * project's level is not accepted and syntax up to it is (the newest level the compiler supports
   * if NetBeans has no answer).
   *
   * @param source the file's text
   * @param file the file
   * @return the parsed unit
   */
  CompilationUnit parse(String source, FileObject file) {
    return parse(source, unitName(file), complianceOf(SourceLevelQuery.getSourceLevel(file)));
  }

  static String complianceOf(@Nullable String sourceLevel) {
    return sourceLevel != null ? sourceLevel : JavaCore.latestSupportedJavaVersion();
  }

  private CompilationUnit parse(String source, String unitName, String compliance) {
    ASTParser parser = ASTParser.newParser(AST.getJLSLatest());
    Map<String, String> options = JavaCore.getOptions();
    JavaCore.setComplianceOptions(compliance, options);
    parser.setCompilerOptions(options);
    parser.setKind(ASTParser.K_COMPILATION_UNIT);
    parser.setResolveBindings(true);
    parser.setBindingsRecovery(true);
    parser.setEnvironment(classpathEntries, sourcepathEntries, null, true);
    parser.setUnitName(unitName);
    parser.setSource(source.toCharArray());
    return (CompilationUnit) parser.createAST(null);
  }

  /**
   * The name the compiler is given for a unit: the file's absolute path, as for the units it finds
   * on the source path itself. A bare file name does not match them on Windows, so the compiler
   * would load the type a second time from the source path, and bindings of the two copies differ.
   *
   * @param file the file
   * @return its absolute path, or its name if it is not on disk
   */
  static String unitName(FileObject file) {
    File local = FileUtil.toFile(file);
    return local != null ? local.getAbsolutePath() : file.getNameExt();
  }

  /**
   * Parses the file the hint fires on and remembers it, so that a {@code Change} for it (from
   * {@link #apply}) can be written back.
   *
   * @param file the file
   * @param source its current text
   * @return the parsed unit
   */
  CompilationUnit parseAnchor(FileObject file, String source) {
    CompilationUnit unit = parse(source, file);
    unitFiles.put(unit, file);
    unitSources.put(unit, source);
    return unit;
  }

  /**
   * A view for one computation: it shares the environment and the parsed anchor with this project,
   * but owns its sessions and unit bookkeeping. A session collects the edits made to its file, so
   * one that outlived or was shared between fixes would add the next fix's edits to this one's (an
   * annotation twice).
   *
   * @return the view
   */
  StandaloneProject fork() {
    return new StandaloneProject(this);
  }

  /**
   * Applies a fix's changes to the current text of every file it touches. A fix with more than one
   * change (opening a library member together with its non-public enclosing classes, say) is one
   * unit: if any change does not apply, every caller treats an empty result as "nothing to do"
   * ({@code newTexts.isEmpty() ? null : …}), so a partial result here would silently write only
   * some of the changes instead.
   *
   * @param fix the fix, computed from a unit {@link #parseAnchor} or {@link #sessionFor} returned
   * @return the new text by file, or empty if a change does not apply to its file's current text
   */
  Map<FileObject, String> apply(GlassBoxFixes.Fix fix) {
    Map<FileObject, String> result = new LinkedHashMap<>();
    for (GlassBoxFixes.Change change : fix.changes()) {
      FileObject file = unitFiles.get(change.unit());
      String source = unitSources.get(change.unit());
      if (file == null || source == null) {
        return Map.of();
      }
      Document document = new Document(source);
      try {
        change.edit().apply(document);
      } catch (Exception e) {
        return Map.of();
      }
      result.put(file, document.get());
    }
    return result;
  }

  @Override
  public Openers.Origin originOf(ITypeBinding type) {
    if (!type.isFromSource()) {
      return Openers.Origin.LIBRARY;
    }
    FileObject file = declaringFile(topLevel(type).getQualifiedName());
    return file == null ? Openers.Origin.LIBRARY : originOf(file);
  }

  /** The origin of a declaring source file, as the fix engine decides it. */
  Openers.Origin originOf(FileObject file) {
    if (isSiblingWithoutGlassBox(file)) {
      return Openers.Origin.LIBRARY;
    }
    return TestCode.isTestFile(file) ? Openers.Origin.TEST_SOURCE : Openers.Origin.MAIN_SOURCE;
  }

  /** A sibling module's source is opened in place only if that module uses GlassBox itself. */
  private boolean isSiblingWithoutGlassBox(FileObject file) {
    return siblingRoots.stream().anyMatch(root -> FileUtil.isParentOf(root, file))
        && !usesGlassBox.test(file);
  }

  @Override
  public @Nullable Session sessionFor(ITypeBinding type) {
    FileObject file = declaringFile(topLevel(type).getQualifiedName());
    if (file == null) {
      return null;
    }
    return sessions.computeIfAbsent(file.getPath(), path -> newSession(file));
  }

  @Override
  public @Nullable Session newSessionFor(ITypeBinding type) {
    FileObject file = declaringFile(topLevel(type).getQualifiedName());
    return file == null ? null : newSession(file);
  }

  private @Nullable Session newSession(FileObject file) {
    try {
      String text = textOf(file);
      CompilationUnit unit = declaringUnit(file, text);
      unitFiles.put(unit, file);
      unitSources.put(unit, text);
      return new Session(unit, text);
    } catch (IOException e) {
      return null;
    }
  }

  /**
   * The parse of a file that declares an opened type, shared by this project's forks while the text
   * does not change: the parse is the costly part, the edits live in each fork's own {@link
   * Session}. Like the anchor, a shared unit must only be used by one computation at a time; the
   * callers that fork already take turns on the parse they share (see {@code ReflectionHint}).
   */
  private CompilationUnit declaringUnit(FileObject file, String text) {
    DeclaringParse cached = declaringParses.get(file.getPath());
    if (cached != null && cached.text().equals(text)) {
      return cached.unit();
    }
    CompilationUnit unit = parse(text, file);
    declaringFileParses++;
    declaringParses.put(file.getPath(), new DeclaringParse(text, unit));
    return unit;
  }

  /**
   * The text to read a file's bindings from: the open document's current text if the file is open
   * in an editor (unsaved edits included, since {@code Session}'s rewrite is later applied to the
   * same editor document), otherwise the file's own bytes decoded with its {@link
   * FileEncodingQuery} encoding (not hardcoded UTF-8).
   */
  private static String textOf(FileObject file) throws IOException {
    StyledDocument document = openDocument(file);
    if (document != null) {
      try {
        return document.getText(0, document.getLength());
      } catch (BadLocationException e) {
        throw new IOException(e);
      }
    }
    return new String(file.asBytes(), FileEncodingQuery.getEncoding(file));
  }

  private static @Nullable StyledDocument openDocument(FileObject file) {
    try {
      EditorCookie cookie = DataObject.find(file).getLookup().lookup(EditorCookie.class);
      return cookie == null ? null : cookie.getDocument();
    } catch (DataObjectNotFoundException e) {
      return null;
    }
  }

  @Override
  public @Nullable ITypeBinding find(String binaryName) {
    String sourceName = binaryName.replace('$', '.');
    String probe = "class __GlassBoxProbe__ { Class<?> t = " + sourceName + ".class; }";
    CompilationUnit unit = parse(probe, "__GlassBoxProbe__.java");
    ITypeBinding[] found = {null};
    unit.accept(
        new ASTVisitor() {
          @Override
          public boolean visit(TypeLiteral node) {
            ITypeBinding binding = node.getType().resolveBinding();
            if (binding != null) {
              found[0] = binding;
            }
            return false;
          }
        });
    return found[0];
  }

  /**
   * The GlassBox policy of the project, as the build wrote it above its source roots, or the
   * defaults before the first build.
   *
   * @return the policy
   */
  @Override
  public Policy policy() {
    if (policy == null) {
      policy = Policy.defaults();
      for (FileObject root : sourcePath == null ? new FileObject[0] : sourcePath.getRoots()) {
        File local = FileUtil.toFile(root);
        if (local != null) {
          // A file in the root, as TestCode.isTestFolder asks: the lookup starts at its folder.
          policy = PolicyFiles.near(new File(local, "Probe.java").toPath());
          break;
        }
      }
    }
    return policy;
  }

  /** The file that declares a type, by its expected location on the source path. */
  @Nullable FileObject declaringFile(String qualifiedName) {
    if (sourcePath == null) {
      return null;
    }
    String relative = qualifiedName.replace('.', '/') + ".java";
    FileObject found = sourcePath.findResource(relative);
    if (found != null) {
      return found;
    }
    // A source root that is not itself the package root (for example a test harness that keeps
    // every file under one root): fall back to a search by file name, in the file of that package.
    int lastDot = qualifiedName.lastIndexOf('.');
    String fileName = qualifiedName.substring(lastDot + 1) + ".java";
    String packageName = lastDot < 0 ? "" : qualifiedName.substring(0, lastDot);
    for (FileObject root : sourcePath.getRoots()) {
      FileObject byName = findByName(root, fileName, packageName);
      if (byName != null) {
        return byName;
      }
    }
    return null;
  }

  private static @Nullable FileObject findByName(
      FileObject dir, String fileName, String packageName) {
    for (FileObject child : dir.getChildren()) {
      if (child.isFolder()) {
        FileObject found = findByName(child, fileName, packageName);
        if (found != null) {
          return found;
        }
      } else if (child.getNameExt().equals(fileName) && declaresPackage(child, packageName)) {
        return child;
      }
    }
    return null;
  }

  /** Whether the file's package declaration names the package; a file that cannot be read, no. */
  private static boolean declaresPackage(FileObject file, String packageName) {
    try {
      Matcher declaration = PACKAGE.matcher(file.asText());
      return packageName.equals(
          declaration.find() ? declaration.group(1).replaceAll("\\s", "") : "");
    } catch (IOException e) {
      return false;
    }
  }

  private static ITypeBinding topLevel(ITypeBinding type) {
    ITypeBinding current = type.getErasure();
    while (current.getDeclaringClass() != null) {
      current = current.getDeclaringClass();
    }
    return current;
  }
}
