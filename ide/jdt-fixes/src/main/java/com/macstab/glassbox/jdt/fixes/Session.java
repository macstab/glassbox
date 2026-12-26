/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.jdt.fixes;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.eclipse.jdt.core.JavaCore;
import org.eclipse.jdt.core.dom.AST;
import org.eclipse.jdt.core.dom.ASTNode;
import org.eclipse.jdt.core.dom.CompilationUnit;
import org.eclipse.jdt.core.dom.ITypeBinding;
import org.eclipse.jdt.core.dom.ImportDeclaration;
import org.eclipse.jdt.core.dom.rewrite.ASTRewrite;
import org.eclipse.jdt.core.dom.rewrite.ListRewrite;
import org.eclipse.jdt.core.formatter.DefaultCodeFormatterConstants;
import org.eclipse.jface.text.BadLocationException;
import org.eclipse.jface.text.Document;
import org.eclipse.jface.text.TextUtilities;
import org.eclipse.text.edits.InsertEdit;
import org.eclipse.text.edits.TextEdit;

/**
 * The changes to one compilation unit in one {@link ASTRewrite}, imports included, so the rewrite
 * of an access, a new annotation and the imports never overlap. Works without a Java element, as
 * the Java language server needs it.
 */
public final class Session {

  private final CompilationUnit unit;
  private final String source;
  private final ASTRewrite rewrite;
  private final Map<String, String> imported = new LinkedHashMap<>();
  private final Set<String> added = new LinkedHashSet<>();
  private final Set<String> removed = new LinkedHashSet<>();
  private final List<InsertEdit> inserts = new ArrayList<>();
  private final List<String> annotations = new ArrayList<>();

  /**
   * Starts the changes of a unit.
   *
   * @param unit the unit, parsed with bindings
   * @param source its current source text
   */
  public Session(CompilationUnit unit, String source) {
    this.unit = unit;
    this.source = source;
    this.rewrite = ASTRewrite.create(unit.getAST());
    for (Object item : unit.imports()) {
      ImportDeclaration declaration = (ImportDeclaration) item;
      if (!declaration.isStatic() && !declaration.isOnDemand()) {
        String name = declaration.getName().getFullyQualifiedName();
        imported.put(name.substring(name.lastIndexOf('.') + 1), name);
      }
    }
  }

  /**
   * The unit.
   *
   * @return the parsed unit the changes apply to
   */
  public CompilationUnit unit() {
    return unit;
  }

  /**
   * The AST of the unit.
   *
   * @return the AST that new nodes are created in
   */
  public AST ast() {
    return unit.getAST();
  }

  /**
   * The rewrite of the unit.
   *
   * @return the rewrite that collects the changes
   */
  public ASTRewrite rewrite() {
    return rewrite;
  }

  /**
   * The source text of a node, as it is now.
   *
   * @param node a node of the unit
   * @return its text in the unit's source
   */
  public String text(ASTNode node) {
    return source.substring(node.getStartPosition(), node.getStartPosition() + node.getLength());
  }

  /**
   * The name to write for a type: the simple name, with an import added where needed.
   *
   * @param type the type
   * @return the name
   */
  public String typeName(ITypeBinding type) {
    ITypeBinding erased = type.getErasure();
    if (erased.isPrimitive()) {
      return erased.getName();
    }
    ITypeBinding top = erased;
    StringBuilder nested = new StringBuilder();
    while (top.getDeclaringClass() != null) {
      nested.insert(0, "." + top.getName());
      top = top.getDeclaringClass().getErasure();
    }
    return typeName(top.getQualifiedName()) + nested;
  }

  /**
   * The name to write for a qualified type name, with an import added where needed.
   *
   * @param qualifiedName for example {@code com.macstab.glassbox.GlassBox}
   * @return the name
   */
  public String typeName(String qualifiedName) {
    int dot = qualifiedName.lastIndexOf('.');
    String simple = qualifiedName.substring(dot + 1);
    String packageName = dot < 0 ? "" : qualifiedName.substring(0, dot);
    String own =
        unit.getPackage() == null ? "" : unit.getPackage().getName().getFullyQualifiedName();
    if (packageName.equals("java.lang")
        || packageName.equals(own)
        || qualifiedName.equals(imported.get(simple))) {
      return simple;
    }
    if (imported.containsKey(simple) || declaresType(simple)) {
      return qualifiedName;
    }
    imported.put(simple, qualifiedName);
    added.add(qualifiedName);
    return simple;
  }

  /**
   * Inserts an annotation before a declaration: on the same line for members, variables and
   * parameters, on a line of its own, with the declaration's indentation, for types.
   *
   * @param declaration the declaration
   * @param annotation the annotation's source text
   */
  public void annotate(ASTNode declaration, String annotation) {
    annotations.add(annotation);
    int offset = declaration.getStartPosition();
    if (declaration instanceof org.eclipse.jdt.core.dom.BodyDeclaration body
        && body.getJavadoc() != null) {
      offset = body.getJavadoc().getStartPosition() + body.getJavadoc().getLength();
      while (offset < source.length() && Character.isWhitespace(source.charAt(offset))) {
        offset++;
      }
    }
    if (declaration instanceof org.eclipse.jdt.core.dom.AbstractTypeDeclaration) {
      int lineStart = source.lastIndexOf('\n', offset - 1) + 1;
      String indentation = source.substring(lineStart, offset);
      String delimiter = TextUtilities.getDefaultLineDelimiter(new Document(source));
      inserts.add(
          new InsertEdit(
              offset, annotation + delimiter + (indentation.isBlank() ? indentation : "")));
    } else {
      inserts.add(new InsertEdit(offset, annotation + " "));
    }
  }

  /** Drops an import that the rewrite made unused. */
  void removeImport(String qualifiedName) {
    removed.add(qualifiedName);
  }

  private boolean declaresType(String simple) {
    for (Object type : unit.types()) {
      if (type instanceof org.eclipse.jdt.core.dom.AbstractTypeDeclaration declaration
          && declaration.getName().getIdentifier().equals(simple)) {
        return true;
      }
    }
    return false;
  }

  private void rewriteImports() {
    ListRewrite list = rewrite.getListRewrite(unit, CompilationUnit.IMPORTS_PROPERTY);
    for (Object item : unit.imports()) {
      ImportDeclaration declaration = (ImportDeclaration) item;
      if (!declaration.isStatic()
          && removed.contains(declaration.getName().getFullyQualifiedName())) {
        list.remove(declaration, null);
      }
    }
    for (String name : added) {
      ImportDeclaration declaration = unit.getAST().newImportDeclaration();
      declaration.setName(unit.getAST().newName(name));
      list.insertLast(declaration, null);
    }
    added.clear();
    removed.clear();
  }

  /**
   * The edit for all changes of this session.
   *
   * @return the edit; empty if nothing changed
   */
  public TextEdit edit() {
    try {
      Document document = new Document(source);
      Map<String, String> options = JavaCore.getOptions();
      // Annotations of members stay on their line; a type's annotation gets a line of its own.
      for (String key :
          new String[] {
            DefaultCodeFormatterConstants.FORMATTER_INSERT_NEW_LINE_AFTER_ANNOTATION_ON_FIELD,
            DefaultCodeFormatterConstants.FORMATTER_INSERT_NEW_LINE_AFTER_ANNOTATION_ON_METHOD,
            DefaultCodeFormatterConstants
                .FORMATTER_INSERT_NEW_LINE_AFTER_ANNOTATION_ON_LOCAL_VARIABLE,
            DefaultCodeFormatterConstants.FORMATTER_INSERT_NEW_LINE_AFTER_ANNOTATION_ON_PARAMETER,
            DefaultCodeFormatterConstants
                .FORMATTER_INSERT_NEW_LINE_AFTER_ANNOTATION_ON_ENUM_CONSTANT
          }) {
        options.put(key, JavaCore.DO_NOT_INSERT);
      }
      rewriteImports();
      TextEdit edit = rewrite.rewriteAST(document, options);
      for (InsertEdit insert : inserts) {
        edit.addChild(insert.copy());
      }
      return edit;
    } catch (IllegalArgumentException e) {
      throw new IllegalStateException("GlassBox: cannot compute the changes of " + name(), e);
    }
  }

  /**
   * The offsets, in the text after {@code edit} is applied, between the quotes of every empty
   * string literal ({@code ""}) of the annotations added with {@link #annotate}: the places for the
   * author's caret. Only for the edit this session just produced; imports and other changes in
   * front of an annotation are accounted for.
   *
   * @param edit the edit of {@link #edit()}, which is left untouched
   * @return the offsets in ascending order, empty if no annotation has an empty literal
   */
  public List<Integer> placeholders(TextEdit edit) {
    if (annotations.isEmpty()) {
      return List.of();
    }
    TextEdit probe = edit.copy();
    try {
      probe.apply(new Document(source));
    } catch (BadLocationException e) {
      // Not reached today: the edit always fits the source of this session (an edit that does not
      // fit throws the unchecked MalformedTreeException); the checked exception must be caught.
      return List.of();
    }
    List<Integer> offsets = new ArrayList<>();
    collectPlaceholders(probe, offsets);
    offsets.sort(null);
    return offsets;
  }

  private void collectPlaceholders(TextEdit edit, List<Integer> offsets) {
    if (edit instanceof InsertEdit insert) {
      for (String annotation : annotations) {
        if (insert.getText().startsWith(annotation)) {
          for (int at = annotation.indexOf("\"\"");
              at >= 0;
              at = annotation.indexOf("\"\"", at + 2)) {
            offsets.add(insert.getOffset() + at + 1);
          }
          return;
        }
      }
    }
    for (TextEdit child : edit.getChildren()) {
      collectPlaceholders(child, offsets);
    }
  }

  /**
   * Applies the edit to the source text, for tests and callers that write the text themselves.
   *
   * @return the new source text
   */
  public String apply() {
    Document document = new Document(source);
    try {
      edit().apply(document);
    } catch (BadLocationException e) {
      throw new IllegalStateException("GlassBox: the edit does not fit " + name(), e);
    }
    return document.get();
  }

  private String name() {
    return unit.getJavaElement() == null ? "the unit" : unit.getJavaElement().getElementName();
  }
}
