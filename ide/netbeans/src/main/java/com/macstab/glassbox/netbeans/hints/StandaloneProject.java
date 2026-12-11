/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.netbeans.hints;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

import javax.swing.text.BadLocationException;
import javax.swing.text.StyledDocument;

import org.eclipse.jdt.core.JavaCore;
import org.eclipse.jdt.core.dom.AST;
import org.eclipse.jdt.core.dom.ASTParser;
import org.eclipse.jdt.core.dom.ASTVisitor;
import org.eclipse.jdt.core.dom.CompilationUnit;
import org.eclipse.jdt.core.dom.ITypeBinding;
import org.eclipse.jdt.core.dom.TypeDeclaration;
import org.eclipse.jdt.core.dom.TypeLiteral;
import org.eclipse.jface.text.Document;
import org.jspecify.annotations.Nullable;
import org.netbeans.api.java.classpath.ClassPath;
import org.netbeans.api.queries.FileEncodingQuery;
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

  private final ClassPath sourcePath;
  private final String[] classpathEntries;
  private final String[] sourcepathEntries;
  private final Map<String, Session> sessions = new HashMap<>();
  private final Map<CompilationUnit, FileObject> unitFiles = new IdentityHashMap<>();
  private final Map<CompilationUnit, String> unitSources = new IdentityHashMap<>();
  private @Nullable Policy policy;

  /**
   * Builds the environment (classpath, sourcepath) from the classpath of a file in the project.
   *
   * @param anchor a file of the project, usually the one the hint fires on
   */
  StandaloneProject(FileObject anchor) {
    this(
        ClassPath.getClassPath(anchor, ClassPath.SOURCE),
        ClassPath.getClassPath(anchor, ClassPath.COMPILE));
  }

  /**
   * Builds the environment from explicit classpaths, without needing a registered {@code
   * ClassPathProvider} (used directly by tests, with {@code ClassPathSupport.createClassPath}).
   *
   * @param sourcePath the source roots
   * @param compilePath the compile (library) roots
   */
  StandaloneProject(@Nullable ClassPath sourcePath, @Nullable ClassPath compilePath) {
    this.sourcePath = sourcePath;
    this.classpathEntries = toFilePaths(compilePath);
    this.sourcepathEntries = toSourcepathEntries(sourcePath);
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
   * glassbox-jdt-fixes}).
   *
   * @param source the source text
   * @param unitName a name ending in {@code .java}, for diagnostics
   * @return the parsed unit
   */
  CompilationUnit parse(String source, String unitName) {
    ASTParser parser = ASTParser.newParser(AST.getJLSLatest());
    Map<String, String> options = JavaCore.getOptions();
    JavaCore.setComplianceOptions("17", options);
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
    CompilationUnit unit = parse(source, unitName(file));
    unitFiles.put(unit, file);
    unitSources.put(unit, source);
    return unit;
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
    if (file == null) {
      return Openers.Origin.LIBRARY;
    }
    return TestCode.isTestFile(file) ? Openers.Origin.TEST_SOURCE : Openers.Origin.MAIN_SOURCE;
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
      CompilationUnit unit = parse(text, unitName(file));
      unitFiles.put(unit, file);
      unitSources.put(unit, text);
      return new Session(unit, text);
    } catch (IOException e) {
      return null;
    }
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

  /**
   * The classes of the project's sources, main and test, that extend a type, directly or not. Only
   * the files that name one of them after {@code extends} are parsed; the rest is read as text.
   *
   * @param type the type
   * @return the subclasses
   */
  @Override
  public List<ITypeBinding> subclassesOf(ITypeBinding type) {
    List<ITypeBinding> result = new ArrayList<>();
    if (sourcePath == null) {
      return result;
    }
    Map<FileObject, String> texts = new LinkedHashMap<>();
    for (FileObject root : sourcePath.getRoots()) {
      collectSources(root, texts);
    }
    String key = type.getErasure().getKey();
    Set<String> keys = new HashSet<>();
    Set<String> names = new LinkedHashSet<>(List.of(type.getErasure().getName()));
    Set<FileObject> parsed = new HashSet<>();
    boolean found = true;
    while (found) {
      found = false;
      Pattern extending =
          Pattern.compile(
              "\\bextends\\s+(?:[\\w$]+\\s*\\.\\s*)*(?:"
                  + String.join("|", names.stream().map(Pattern::quote).toList())
                  + ")\\b");
      for (Map.Entry<FileObject, String> entry : texts.entrySet()) {
        if (parsed.contains(entry.getKey()) || !extending.matcher(entry.getValue()).find()) {
          continue;
        }
        parsed.add(entry.getKey());
        for (ITypeBinding subclass :
            subclassesIn(parse(entry.getValue(), unitName(entry.getKey())), key)) {
          if (keys.add(subclass.getKey())) {
            result.add(subclass);
            names.add(subclass.getName());
            found = true;
          }
        }
      }
    }
    return result;
  }

  /** The types declared in a unit whose superclasses include the type with {@code key}. */
  private static List<ITypeBinding> subclassesIn(CompilationUnit unit, String key) {
    List<ITypeBinding> result = new ArrayList<>();
    unit.accept(
        new ASTVisitor() {
          @Override
          public boolean visit(TypeDeclaration node) {
            ITypeBinding binding = node.resolveBinding();
            for (ITypeBinding current = binding == null ? null : binding.getSuperclass();
                current != null;
                current = current.getSuperclass()) {
              if (current.getErasure().getKey().equals(key)) {
                result.add(binding);
                break;
              }
            }
            return true;
          }
        });
    return result;
  }

  private static void collectSources(FileObject dir, Map<FileObject, String> texts) {
    for (FileObject child : dir.getChildren()) {
      if (child.isFolder()) {
        collectSources(child, texts);
      } else if ("java".equals(child.getExt()) && !texts.containsKey(child)) {
        try {
          texts.put(child, textOf(child));
        } catch (IOException e) {
          // Unreadable: it cannot be parsed either.
        }
      }
    }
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
    // every file under one root): fall back to a search by file name.
    String fileName = qualifiedName.substring(qualifiedName.lastIndexOf('.') + 1) + ".java";
    for (FileObject root : sourcePath.getRoots()) {
      FileObject byName = findByName(root, fileName);
      if (byName != null) {
        return byName;
      }
    }
    return null;
  }

  private static @Nullable FileObject findByName(FileObject dir, String fileName) {
    for (FileObject child : dir.getChildren()) {
      if (child.isFolder()) {
        FileObject found = findByName(child, fileName);
        if (found != null) {
          return found;
        }
      } else if (child.getNameExt().equals(fileName)) {
        return child;
      }
    }
    return null;
  }

  private static ITypeBinding topLevel(ITypeBinding type) {
    ITypeBinding current = type.getErasure();
    while (current.getDeclaringClass() != null) {
      current = current.getDeclaringClass();
    }
    return current;
  }
}
