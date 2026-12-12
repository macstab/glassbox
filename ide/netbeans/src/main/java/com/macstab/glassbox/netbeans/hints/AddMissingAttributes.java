/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.netbeans.hints;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import javax.lang.model.element.Element;
import javax.lang.model.element.TypeElement;
import javax.swing.text.Position;
import javax.swing.text.StyledDocument;

import org.jspecify.annotations.Nullable;
import org.netbeans.api.java.source.CompilationInfo;
import org.netbeans.spi.editor.hints.ChangeInfo;
import org.netbeans.spi.editor.hints.Fix;
import org.openide.cookies.EditorCookie;
import org.openide.filesystems.FileObject;
import org.openide.loaders.DataObject;
import org.openide.text.NbDocument;

import com.macstab.glassbox.rules.OpeningSuggestions;
import com.macstab.glassbox.rules.Policy;
import com.sun.source.tree.AnnotationTree;
import com.sun.source.tree.AssignmentTree;
import com.sun.source.tree.ExpressionTree;
import com.sun.source.tree.IdentifierTree;
import com.sun.source.util.SourcePositions;
import com.sun.source.util.TreePath;

/**
 * Adds the attributes a declaration lacks for the rules and the project's policy (GB0110, GB0112)
 * as empty placeholders, with the caret in the first: the author fills them in, nothing is
 * invented. The same fix as in the IntelliJ, Eclipse and VS Code plugins: the missing attributes go
 * to the end, {@code value} before {@code until}, and a lone reason gets its name
 * ({@code @GlassBox("why")} becomes {@code @GlassBox(value = "why", until = "")}). On
 * {@code @GlassBoxFor} the reason is {@code reason}, and there is no {@code until} yet.
 */
final class AddMissingAttributes implements Fix {

  static final String LABEL = "Add missing GlassBox attributes";

  private static final String GLASSBOX_FOR = "com.macstab.glassbox.api.GlassBoxFor";

  /**
   * The text of the file with the attributes added.
   *
   * @param text the new text of the whole file
   * @param caret the offset in {@code text} inside the first placeholder
   */
  record Edit(String text, int caret) {}

  private final String label;
  private final FileObject file;
  private final String before;
  private final Edit edit;

  AddMissingAttributes(FileObject file, String before, Edit edit) {
    this(LABEL, file, before, edit);
  }

  /** The same fix under another label: it writes a computed text and puts the caret in it. */
  AddMissingAttributes(String label, FileObject file, String before, Edit edit) {
    this.label = label;
    this.file = file;
    this.before = before;
    this.edit = edit;
  }

  /**
   * The attributes an annotation lacks, added to the file's text.
   *
   * @param info the parsed file
   * @param path the {@code @GlassBox} or {@code @GlassBoxFor} annotation
   * @param policy the project's policy
   * @return the edit, or {@code null} if nothing is missing
   */
  static @Nullable Edit compute(CompilationInfo info, TreePath path, Policy policy) {
    if (!(path.getLeaf() instanceof AnnotationTree annotation)) {
      return null;
    }
    Element type = info.getTrees().getElement(new TreePath(path, annotation.getAnnotationType()));
    boolean glassBoxFor =
        type instanceof TypeElement element
            && element.getQualifiedName().contentEquals(GLASSBOX_FOR);
    SourcePositions positions = info.getTrees().getSourcePositions();
    Set<String> declared = new HashSet<>();
    ExpressionTree unnamed = null;
    for (ExpressionTree argument : annotation.getArguments()) {
      if (argument instanceof AssignmentTree assignment
          && assignment.getVariable() instanceof IdentifierTree name
          && !isSynthetic(positions, info, assignment)) {
        declared.add(name.getName().toString());
      } else {
        unnamed =
            argument instanceof AssignmentTree assignment ? assignment.getExpression() : argument;
        declared.add("value");
      }
    }
    List<String> missing = new ArrayList<>();
    for (String attribute :
        OpeningSuggestions.requiredAttributes(policy, declared.contains("accept"))) {
      String name = !glassBoxFor ? attribute : "value".equals(attribute) ? "reason" : null;
      if (name != null && !declared.contains(name)) {
        missing.add(name + " = \"\"");
      }
    }
    if (missing.isEmpty()) {
      return null;
    }
    String source = info.getText();
    int end = (int) positions.getEndPosition(info.getCompilationUnit(), annotation);
    String added = String.join(", ", missing);
    int at;
    String insertion;
    if (!annotation.getArguments().isEmpty()) {
      at = end - 1;
      insertion = ", " + added;
    } else if (source.charAt(end - 1) == ')') {
      at = end - 1;
      insertion = added;
    } else {
      at = end;
      insertion = "(" + added + ")";
    }
    String text = source.substring(0, at) + insertion + source.substring(at);
    int caret = at + insertion.indexOf("\"\"") + 1;
    if (unnamed != null) {
      int start = (int) positions.getStartPosition(info.getCompilationUnit(), unnamed);
      text = text.substring(0, start) + "value = " + text.substring(start);
      caret += "value = ".length();
    }
    return new Edit(text, caret);
  }

  /**
   * Whether javac made up the {@code value =} of a lone reason: attribution turns
   * {@code @GlassBox("why")} into an assignment whose name is not in the source.
   */
  private static boolean isSynthetic(
      SourcePositions positions, CompilationInfo info, AssignmentTree assignment) {
    long name = positions.getStartPosition(info.getCompilationUnit(), assignment.getVariable());
    long value = positions.getStartPosition(info.getCompilationUnit(), assignment.getExpression());
    return name < 0 || name == value;
  }

  @Override
  public String getText() {
    return label;
  }

  @Override
  public @Nullable ChangeInfo implement() throws Exception {
    EditorCookie editor = DataObject.find(file).getLookup().lookup(EditorCookie.class);
    StyledDocument document = editor == null ? null : editor.openDocument();
    if (document == null || !document.getText(0, document.getLength()).equals(before)) {
      // The file changed since the hint was computed; its next run offers a fresh fix.
      return null;
    }
    ApplyFileEditsFix.replaceChanged(document, edit.text());
    Position caret = NbDocument.createPosition(document, edit.caret(), Position.Bias.Forward);
    return new ChangeInfo(file, caret, caret);
  }
}
