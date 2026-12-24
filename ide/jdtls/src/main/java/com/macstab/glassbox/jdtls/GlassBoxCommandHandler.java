/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.jdtls;

import java.net.URI;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.eclipse.core.resources.IFile;
import org.eclipse.core.resources.ResourcesPlugin;
import org.eclipse.core.runtime.IProgressMonitor;
import org.eclipse.jdt.core.ICompilationUnit;
import org.eclipse.jdt.core.IJavaElement;
import org.eclipse.jdt.core.IJavaProject;
import org.eclipse.jdt.core.JavaCore;
import org.eclipse.jdt.core.dom.CompilationUnit;
import org.eclipse.jdt.core.search.SearchMatch;
import org.eclipse.jdt.ls.core.internal.IDelegateCommandHandler;
import org.jspecify.annotations.Nullable;

import com.macstab.glassbox.jdt.fixes.AnnotationCompletions;
import com.macstab.glassbox.jdt.fixes.DeclarationChecks;
import com.macstab.glassbox.jdt.fixes.GlassBoxCompletions;
import com.macstab.glassbox.jdt.fixes.GlassBoxFixes;
import com.macstab.glassbox.jdt.fixes.GlassBoxParticipant;
import com.macstab.glassbox.jdt.fixes.GlassBoxProjects;
import com.macstab.glassbox.jdt.fixes.JavaModelProject;
import com.macstab.glassbox.jdt.fixes.ReflectionUsages;
import com.macstab.glassbox.jdt.fixes.TestUses;

/**
 * The GlassBox command of the Java language server, {@value #FIXES}: the fixes at a place of test
 * code, for the code actions of the VS Code extension.
 *
 * <p>Arguments: the document URI, the offset, the length and the kind ({@value #ACCESS} for an
 * access error, {@value #REFLECTION} for reflective access, {@value #ATTRIBUTES} for a declaration
 * that lacks attributes, {@value #AUDIT} to add {@code @GlassBoxAudit} to an opened element).
 * Result: a list of fixes, each with {@code title} and {@code changes}, a list of {@code uri},
 * {@code range} and {@code newText}; a change with values to fill also has {@code snippet}, its
 * {@code newText} as a snippet with a tab stop in each empty value.
 *
 * <p>{@value #ANNOTATION_COMPLETIONS}: the suggestions inside the arguments of a GlassBox
 * annotation (the {@code accept} conflicts, the {@code risk} of an audit, the versions for {@code
 * until}). Arguments: the document URI and the cursor's offset. Result: {@code start}, the LSP
 * position the suggestions replace from, and {@code items} with {@code label} and {@code text}.
 *
 * <p>{@value #USES}: the uses in test code of the member at a place, for the code lens of the VS
 * Code extension to resolve lazily instead of searching the whole project for every member {@value
 * #OPENED} reports. Arguments: the document URI and the member's LSP position ({@code line}, {@code
 * character}). Result: a list of locations, each with {@code uri} and {@code range}; a match
 * without a resource location is left out.
 *
 * <p>{@value #REFLECTION_USAGES}: the reflective access in test code the rewrite replaces, for the
 * command "GlassBox: Find reflection usages" of the VS Code extension. Argument: a document URI, or
 * none for every test unit of the workspace. Result: a list of {@code uri}, {@code range} and
 * {@code message}.
 *
 * <p>{@value #TEST_CLASSPATH}: the classpath of a test launch with the opened copies of the last
 * build, for the debug configurations of the Test Runner for Java. Arguments: the project name and
 * the launch's class path. Result: {@code classPaths}, with {@code warning} the message when the
 * copies are missing or older than the code; the launch still starts, without them.
 */
public final class GlassBoxCommandHandler implements IDelegateCommandHandler {

  static final String FIXES = "glassbox.fixes";
  static final String DECLARATIONS = "glassbox.declarations";
  static final String OPENED = "glassbox.opened";
  static final String USES = "glassbox.uses";
  static final String COMPLETIONS = "glassbox.completions";
  static final String ANNOTATION_COMPLETIONS = "glassbox.annotationCompletions";
  static final String REFLECTION_USAGES = "glassbox.reflectionUsages";
  static final String TEST_CLASSPATH = "glassbox.testClasspath";
  static final String ACCESS = "access";
  static final String REFLECTION = "reflection";
  static final String ATTRIBUTES = "attributes";
  static final String AUDIT = "audit";

  /** Creates the handler; the language server instantiates it. */
  public GlassBoxCommandHandler() {}

  @Override
  public Object executeCommand(String commandId, List<Object> arguments, IProgressMonitor monitor)
      throws Exception {
    if (OPENED.equals(commandId) && !arguments.isEmpty()) {
      return opened(String.valueOf(arguments.get(0)));
    }
    if (USES.equals(commandId) && arguments.size() >= 2) {
      return uses(String.valueOf(arguments.get(0)), arguments.get(1), monitor);
    }
    if (COMPLETIONS.equals(commandId) && arguments.size() >= 2) {
      return completions(
          String.valueOf(arguments.get(0)), ((Number) arguments.get(1)).intValue(), monitor);
    }
    if (ANNOTATION_COMPLETIONS.equals(commandId) && arguments.size() >= 2) {
      return annotationCompletions(
          String.valueOf(arguments.get(0)), ((Number) arguments.get(1)).intValue());
    }
    if (REFLECTION_USAGES.equals(commandId)) {
      return reflectionUsages(
          arguments.isEmpty() ? null : String.valueOf(arguments.get(0)), monitor);
    }
    if (TEST_CLASSPATH.equals(commandId) && arguments.size() >= 2) {
      return TestClasspath.resolve(
          String.valueOf(arguments.get(0)),
          paths(arguments.get(1)),
          arguments.size() > 2 ? paths(arguments.get(2)) : null);
    }
    if (DECLARATIONS.equals(commandId) && !arguments.isEmpty()) {
      return declarations(String.valueOf(arguments.get(0)));
    }
    if (!FIXES.equals(commandId) || arguments.size() < 4) {
      return List.of();
    }
    ICompilationUnit unit = unit(String.valueOf(arguments.get(0)));
    String kind = String.valueOf(arguments.get(3));
    // Declarations lack attributes in main code (@GlassBox) and test code (@GlassBoxFor) alike; the
    // optional audit is for main code only, as in the other IDEs.
    if (unit == null) {
      return List.of();
    }
    if (!ATTRIBUTES.equals(kind) && JavaModelProject.isTest(unit) == AUDIT.equals(kind)) {
      return List.of();
    }
    if ((ACCESS.equals(kind) || REFLECTION.equals(kind)) && !usesGlassBox(unit)) {
      return List.of();
    }
    int offset = ((Number) arguments.get(1)).intValue();
    int length = ((Number) arguments.get(2)).intValue();
    String source = unit.getSource();
    CompilationUnit ast = JavaModelProject.parse(unit);
    JavaModelProject project = new JavaModelProject(unit.getJavaProject());
    List<GlassBoxFixes.Fix> fixes =
        switch (kind) {
          case ACCESS -> GlassBoxFixes.forAccessError(ast, source, offset, length, project);
          case REFLECTION -> GlassBoxFixes.forReflection(ast, source, offset, project);
          case ATTRIBUTES ->
              GlassBoxFixes.forMissingAttributes(ast, offset, GlassBoxParticipant.policy(unit));
          case AUDIT -> GlassBoxFixes.forAudit(ast, source, offset);
          default -> List.of();
        };
    List<Object> result = new ArrayList<>();
    for (GlassBoxFixes.Fix fix : fixes) {
      Map<String, Object> converted = convert(fix);
      if (converted != null) {
        result.add(converted);
      }
    }
    return result;
  }

  /**
   * The members after the dot at {@code dot} that the test cannot access yet and GlassBox can open:
   * {@code name}, {@code method}, {@code parameters}, {@code type} and {@code how}.
   */
  private static List<Object> completions(String uri, int dot, IProgressMonitor monitor)
      throws Exception {
    ICompilationUnit unit = unit(uri);
    if (unit == null || !JavaModelProject.isTest(unit) || !usesGlassBox(unit)) {
      return List.of();
    }
    List<Object> result = new ArrayList<>();
    for (GlassBoxCompletions.Item item :
        GlassBoxCompletions.notOpened(
            JavaModelProject.parse(unit, monitor),
            dot,
            new JavaModelProject(unit.getJavaProject()))) {
      Map<String, Object> converted = new LinkedHashMap<>();
      converted.put("name", item.name());
      converted.put("method", item.method());
      converted.put("parameters", item.parameters());
      converted.put("type", item.type());
      converted.put("how", item.how());
      result.add(converted);
    }
    return result;
  }

  /**
   * What completion offers inside the arguments of a GlassBox annotation at {@code offset}: {@code
   * start}, the LSP position the suggestions replace from (up to the cursor), and {@code items},
   * each with {@code label} and {@code text}.
   */
  private static Map<String, Object> annotationCompletions(String uri, int offset)
      throws Exception {
    ICompilationUnit unit = unit(uri);
    String source = unit == null ? null : unit.getSource();
    Map<String, Object> result = new LinkedHashMap<>();
    result.put("items", List.of());
    if (source == null || !source.contains("GlassBox")) {
      return result;
    }
    AnnotationCompletions.Completions completions =
        AnnotationCompletions.at(source, offset, GlassBoxParticipant.policy(unit));
    List<Object> items = new ArrayList<>();
    for (AnnotationCompletions.Item item : completions.items()) {
      items.add(annotationCompletion(source, item));
    }
    result.put("start", LspEdits.position(source, completions.replaceStart()));
    result.put("items", items);
    return result;
  }

  /**
   * One suggestion: {@code label}, {@code text}, and where it needs an import for its short form,
   * {@code shortText} and the {@code importEdit} ({@code start} position and {@code newText}) that
   * lets a client insert {@code shortText} instead of {@code text}.
   */
  static Map<String, Object> annotationCompletion(String source, AnnotationCompletions.Item item) {
    Map<String, Object> entry = new LinkedHashMap<>();
    entry.put("label", item.label());
    entry.put("text", item.text());
    if (item.importName() != null && item.shortText() != null) {
      AnnotationCompletions.Insertion insertion =
          AnnotationCompletions.importInsertion(source, item.importName());
      Map<String, Object> importEdit = new LinkedHashMap<>();
      importEdit.put("start", LspEdits.position(source, insertion.offset()));
      importEdit.put("newText", insertion.text());
      entry.put("shortText", item.shortText());
      entry.put("importEdit", importEdit);
    }
    return entry;
  }

  /**
   * The declaration problems of a document, as LSP diagnostics: {@code range}, {@code severity} (1
   * error, 2 warning, 3 information) and {@code message}.
   */
  private static List<Object> declarations(String uri) throws Exception {
    ICompilationUnit unit = unit(uri);
    if (unit == null) {
      return List.of();
    }
    String source = unit.getSource();
    if (source == null || !DeclarationChecks.concerns(source)) {
      return List.of();
    }
    List<Object> result = new ArrayList<>();
    for (DeclarationChecks.Problem problem :
        DeclarationChecks.check(
            JavaModelProject.parse(unit),
            JavaModelProject.isTest(unit),
            new JavaModelProject(unit.getJavaProject()),
            GlassBoxParticipant.policy(unit))) {
      Map<String, Object> range = new LinkedHashMap<>();
      range.put("start", LspEdits.position(source, problem.start()));
      range.put("end", LspEdits.position(source, problem.start() + problem.length()));
      Map<String, Object> diagnostic = new LinkedHashMap<>();
      diagnostic.put("range", range);
      diagnostic.put(
          "severity",
          switch (problem.severity()) {
            case ERROR -> 1;
            case WARN -> 2;
            default -> 3;
          });
      diagnostic.put("message", problem.message());
      result.add(diagnostic);
    }
    return result;
  }

  /** The reflective access of one test document, or of every test unit of the workspace. */
  private static List<Object> reflectionUsages(@Nullable String uri, IProgressMonitor monitor)
      throws Exception {
    List<ICompilationUnit> units = new ArrayList<>();
    if (uri != null) {
      ICompilationUnit unit = unit(uri);
      if (unit != null && JavaModelProject.isTest(unit) && usesGlassBox(unit)) {
        units.add(unit);
      }
    } else {
      for (IJavaProject project :
          JavaCore.create(ResourcesPlugin.getWorkspace().getRoot()).getJavaProjects()) {
        if (GlassBoxProjects.usesGlassBox(project)) {
          units.addAll(ReflectionUsages.testUnits(project));
        }
      }
    }
    List<Object> result = new ArrayList<>();
    for (ICompilationUnit unit : units) {
      if (monitor != null && monitor.isCanceled()) {
        break;
      }
      String source = unit.getSource();
      URI location = unit.getResource() == null ? null : unit.getResource().getLocationURI();
      if (source == null || location == null || !ReflectionUsages.mayContain(source)) {
        continue;
      }
      for (ReflectionUsages.Usage usage :
          ReflectionUsages.in(
              JavaModelProject.parse(unit, monitor),
              source,
              new JavaModelProject(unit.getJavaProject()))) {
        Map<String, Object> range = new LinkedHashMap<>();
        range.put("start", LspEdits.position(source, usage.offset()));
        range.put("end", LspEdits.position(source, usage.offset() + usage.length()));
        Map<String, Object> entry = new LinkedHashMap<>();
        entry.put("uri", lspUri(location));
        entry.put("range", range);
        entry.put("message", usage.message());
        result.add(entry);
      }
    }
    return result;
  }

  /** The members of a document {@code @GlassBox} opens: {@code range} of the name and message. */
  private static List<Object> opened(String uri) throws Exception {
    ICompilationUnit unit = unit(uri);
    String source = unit == null ? null : unit.getSource();
    if (source == null || !source.contains("GlassBox") || JavaModelProject.isTest(unit)) {
      return List.of();
    }
    List<Object> result = new ArrayList<>();
    for (DeclarationChecks.Opened opened : DeclarationChecks.opened(JavaModelProject.parse(unit))) {
      Map<String, Object> range = new LinkedHashMap<>();
      range.put("start", LspEdits.position(source, opened.start()));
      range.put("end", LspEdits.position(source, opened.start() + opened.length()));
      Map<String, Object> entry = new LinkedHashMap<>();
      entry.put("range", range);
      entry.put("message", opened.message());
      result.add(entry);
    }
    return result;
  }

  /**
   * The uses in test code of the element at a document position: every reference the search engine
   * finds in test sources, also the ones it calls potential (it may not see the opening).
   */
  private static List<Object> uses(String uri, Object position, IProgressMonitor monitor)
      throws Exception {
    ICompilationUnit unit = unit(uri);
    String source = unit == null ? null : unit.getSource();
    int offset = source == null ? -1 : positionOffset(source, position);
    if (offset < 0) {
      return List.of();
    }
    IJavaElement element = TestUses.at(unit, offset);
    if (element == null) {
      return List.of();
    }
    List<Object> result = new ArrayList<>();
    for (SearchMatch match : TestUses.of(element, monitor)) {
      Map<String, Object> location = locationOf(match);
      if (location != null) {
        result.add(location);
      }
    }
    return result;
  }

  /** The entries of a launch path argument, as strings. */
  private static List<String> paths(Object argument) {
    return ((List<?>) argument).stream().map(String::valueOf).toList();
  }

  /** The offset of an LSP position argument ({@code line}, {@code character}), or {@code -1}. */
  static int positionOffset(String source, Object position) {
    if (!(position instanceof Map<?, ?> map)
        || !(map.get("line") instanceof Number line)
        || !(map.get("character") instanceof Number character)) {
      return -1;
    }
    return LspEdits.offset(source, line.intValue(), character.intValue());
  }

  /**
   * The LSP location of a search match, or {@code null} if it has no resource location (for example
   * a match inside a jar without a local file).
   */
  static @Nullable Map<String, Object> locationOf(SearchMatch match) throws Exception {
    URI location = match.getResource() == null ? null : match.getResource().getLocationURI();
    if (location == null || !(match.getElement() instanceof IJavaElement element)) {
      return null;
    }
    if (!(element.getAncestor(IJavaElement.COMPILATION_UNIT) instanceof ICompilationUnit user)) {
      return null;
    }
    String text = user.getSource();
    Map<String, Object> range = new LinkedHashMap<>();
    range.put("start", LspEdits.position(text, match.getOffset()));
    range.put("end", LspEdits.position(text, match.getOffset() + match.getLength()));
    Map<String, Object> result = new LinkedHashMap<>();
    result.put("uri", lspUri(location));
    result.put("range", range);
    return result;
  }

  private static @Nullable Map<String, Object> convert(GlassBoxFixes.Fix fix) throws Exception {
    List<Object> changes = new ArrayList<>();
    for (GlassBoxFixes.Change change : fix.changes()) {
      IJavaElement element = change.unit().getJavaElement();
      if (!(element instanceof ICompilationUnit unit) || unit.getResource() == null) {
        return null;
      }
      URI location = unit.getResource().getLocationURI();
      if (location == null) {
        return null;
      }
      // The placeholders are offsets in the first unit, the one the fix is offered in.
      Map<String, Object> edit =
          new LinkedHashMap<>(
              changes.isEmpty() && !fix.placeholders().isEmpty()
                  ? LspEdits.withPlaceholders(unit.getSource(), change.edit(), fix.placeholders())
                  : LspEdits.of(unit.getSource(), change.edit()));
      edit.put("uri", lspUri(location));
      changes.add(edit);
    }
    Map<String, Object> result = new LinkedHashMap<>();
    result.put("title", fix.label());
    result.put("changes", changes);
    return result;
  }

  /**
   * {@code file:///…}, as LSP clients write file URIs; {@link URI#toString} gives {@code file:/…}.
   */
  static String lspUri(URI location) {
    return "file".equals(location.getScheme())
        ? Path.of(location).toUri().toString()
        : location.toString();
  }

  /** Whether the project of a unit uses GlassBox: elsewhere the server offers nothing. */
  private static boolean usesGlassBox(ICompilationUnit unit) {
    return GlassBoxProjects.usesGlassBox(unit.getJavaProject());
  }

  /**
   * The location of a document URI in the form of the platform. VS Code writes a Windows file as
   * {@code file:///c%3A/dir/F.java}, which the workspace does not find; going through the path
   * gives {@code file:///C:/dir/F.java}. Other URIs stay as they are.
   */
  static URI location(String uri) {
    URI raw = URI.create(uri);
    try {
      return Path.of(raw).toUri();
    } catch (RuntimeException e) {
      return raw;
    }
  }

  private static @Nullable ICompilationUnit unit(String uri) {
    IFile[] files = ResourcesPlugin.getWorkspace().getRoot().findFilesForLocationURI(location(uri));
    // A file can lie in several projects: a root project that contains the folders of its
    // subprojects, or of an included build, is not a Java project, but JavaCore still hands out a
    // handle for it. Only a unit that exists belongs to a Java project's source folder.
    for (IFile file : files) {
      if (JavaCore.create(file) instanceof ICompilationUnit unit && unit.exists()) {
        return unit;
      }
    }
    return null;
  }
}
