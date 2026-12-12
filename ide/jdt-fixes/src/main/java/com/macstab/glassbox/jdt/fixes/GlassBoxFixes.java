/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.jdt.fixes;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.eclipse.jdt.core.dom.ASTNode;
import org.eclipse.jdt.core.dom.AbstractTypeDeclaration;
import org.eclipse.jdt.core.dom.Annotation;
import org.eclipse.jdt.core.dom.ArrayInitializer;
import org.eclipse.jdt.core.dom.BodyDeclaration;
import org.eclipse.jdt.core.dom.CompilationUnit;
import org.eclipse.jdt.core.dom.Expression;
import org.eclipse.jdt.core.dom.FieldDeclaration;
import org.eclipse.jdt.core.dom.IBinding;
import org.eclipse.jdt.core.dom.IMethodBinding;
import org.eclipse.jdt.core.dom.ITypeBinding;
import org.eclipse.jdt.core.dom.MarkerAnnotation;
import org.eclipse.jdt.core.dom.MemberValuePair;
import org.eclipse.jdt.core.dom.MethodDeclaration;
import org.eclipse.jdt.core.dom.MethodInvocation;
import org.eclipse.jdt.core.dom.Name;
import org.eclipse.jdt.core.dom.NodeFinder;
import org.eclipse.jdt.core.dom.NormalAnnotation;
import org.eclipse.jdt.core.dom.SimpleName;
import org.eclipse.jdt.core.dom.SingleMemberAnnotation;
import org.eclipse.jdt.core.dom.Type;
import org.eclipse.text.edits.InsertEdit;
import org.eclipse.text.edits.MultiTextEdit;
import org.eclipse.text.edits.TextEdit;
import org.jspecify.annotations.Nullable;

import com.macstab.glassbox.rules.OpeningSuggestions;
import com.macstab.glassbox.rules.Policy;

/**
 * The GlassBox fixes for an IDE on the Eclipse compiler: what to offer at a place of a test unit,
 * as edits of one or more compilation units. Eclipse and the Java language server of VS Code turn
 * them into their own quick fixes and code actions.
 */
public final class GlassBoxFixes {

  /** What the IDE knows about the project. */
  public interface Project extends ReflectionRewriter.Types {
    /**
     * Where a type comes from.
     *
     * @param type the type
     * @return main sources, test sources or a library
     */
    Openers.Origin originOf(ITypeBinding type);

    /**
     * The unit that declares a type of the main sources, parsed with bindings, and its source.
     *
     * @param type the type
     * @return the session for its unit, or {@code null}
     */
    @Nullable Session sessionFor(ITypeBinding type);

    /**
     * A session of its own for the unit that declares a type, for an alternative fix of the same
     * element: {@link #sessionFor} may hand out one shared session per unit, whose changes the
     * first fix already holds.
     *
     * @param type the type
     * @return a new session for its unit, or {@code null}
     */
    default @Nullable Session newSessionFor(ITypeBinding type) {
      return sessionFor(type);
    }

    /**
     * The project's GlassBox policy, as the build wrote it: what a new declaration must carry.
     *
     * @return the policy, the defaults before the first build
     */
    default Policy policy() {
      return Policy.defaults();
    }
  }

  /**
   * One change of a unit.
   *
   * @param unit the unit
   * @param edit the edit of its source text
   */
  public record Change(CompilationUnit unit, TextEdit edit) {}

  /**
   * A fix to offer.
   *
   * @param label the text the IDE shows
   * @param changes the changes, the test unit's first
   * @param placeholders the offsets, in the first unit's text after the fix, of the empty values
   *     the author has to fill, for the IDE to put the caret there; empty for none, and for a fix
   *     that annotates another unit (an element of the main code opened from a test): the IDE
   *     cannot put the caret into a file it has not opened
   */
  public record Fix(String label, List<Change> changes, List<Integer> placeholders) {

    /**
     * Creates a fix, copying the lists.
     *
     * @param label the text the IDE shows
     * @param changes the changes, the test unit's first
     * @param placeholders the offsets of the empty values to fill
     */
    public Fix {
      changes = List.copyOf(changes);
      placeholders = List.copyOf(placeholders);
    }

    /**
     * Creates a fix without placeholders.
     *
     * @param label the text the IDE shows
     * @param changes the changes, the test unit's first
     */
    public Fix(String label, List<Change> changes) {
      this(label, changes, List.of());
    }
  }

  /** The label of {@link #forMissingAttributes}, the same as in IntelliJ and NetBeans. */
  public static final String ADD_MISSING_ATTRIBUTES = "Add missing GlassBox attributes";

  /** The label of {@link #forAudit}, the same in every IDE. */
  public static final String ADD_AUDIT = "Add @GlassBoxAudit";

  /** Qualified name of {@code @GlassBoxAudit}. */
  static final String GLASSBOX_AUDIT = "com.macstab.glassbox.GlassBoxAudit";

  private GlassBoxFixes() {}

  /**
   * The fix for an access error ("not visible") at a place of test code: open the element.
   *
   * @param unit the test unit, parsed with bindings
   * @param source its source text
   * @param offset where the error is
   * @param length its length
   * @param project the project
   * @return the fixes: for main code {@code @GlassBox} for all tests and only for this test class,
   *     for a library {@code @GlassBoxFor}; empty if nothing opens the element
   */
  public static List<Fix> forAccessError(
      CompilationUnit unit, String source, int offset, int length, Project project) {
    ASTNode node = NodeFinder.perform(unit, offset, length);
    IBinding target = bindingAt(node);
    if (target == null) {
      return List.of();
    }
    ITypeBinding owner = target instanceof ITypeBinding type ? type : Openers.owner(target);
    if (owner == null) {
      return List.of();
    }
    Openers.Way way = Openers.way(target, project.originOf(owner.getErasure()));
    String name = describe(target);
    if (way == Openers.Way.GLASSBOX) {
      String testClass = Openers.testClassName(node);
      List<Fix> fixes = new ArrayList<>();
      Session main = project.sessionFor(owner.getErasure());
      if (main == null || !Openers.openWithGlassBox(main, target, testClass, false, project)) {
        return List.of();
      }
      fixes.add(
          new Fix(
              OpeningSuggestions.openForTests(name),
              List.of(new Change(main.unit(), main.edit()))));
      Session only = testClass == null ? null : project.newSessionFor(owner.getErasure());
      if (only != null && Openers.openWithGlassBox(only, target, testClass, true, project)) {
        fixes.add(
            new Fix(
                OpeningSuggestions.openOnlyForTest(name, testClass),
                List.of(new Change(only.unit(), only.edit()))));
      }
      return fixes;
    }
    if (way == Openers.Way.GLASSBOX_FOR) {
      Session session = new Session(unit, source);
      if (!Openers.openWithGlassBoxForSuggested(session, node, target, project.policy())) {
        return List.of();
      }
      TextEdit edit = session.edit();
      return List.of(
          new Fix(
              OpeningSuggestions.openForThisTestClass(name),
              List.of(new Change(unit, edit)),
              session.placeholders(edit)));
    }
    return List.of();
  }

  /**
   * The rewrite of reflective access at a place of test code into plain Java, with the targets
   * opened.
   *
   * @param unit the test unit, parsed with bindings
   * @param source its source text
   * @param offset a place inside the reflective call
   * @param project the project
   * @return the fixes, at most one
   */
  public static List<Fix> forReflection(
      CompilationUnit unit, String source, int offset, Project project) {
    Session session = new Session(unit, source);
    ReflectionRewriter rewriter = new ReflectionRewriter(session, project);
    ReflectionRewriter.Rewrite rewrite = null;
    for (ASTNode node = NodeFinder.perform(unit, offset, 0);
        node != null && rewrite == null;
        node = node.getParent()) {
      if (node instanceof MethodInvocation call) {
        rewrite = rewriter.find(call);
      }
    }
    if (rewrite == null) {
      return List.of();
    }
    rewrite.apply().run();
    // Keyed by the top-level type's qualified name, not by CompilationUnit identity: a project
    // (JavaModelProject, in Eclipse and the Java language server) parses a fresh unit on every
    // sessionFor call, so two targets of one file (a nested class and a member of its own nested
    // class, say) would otherwise get two Sessions, and so two Changes with conflicting offsets
    // for the same file.
    Map<String, Session> others = new LinkedHashMap<>();
    List<IBinding> glassBoxFor = new ArrayList<>();
    for (IBinding target : rewrite.targets()) {
      ITypeBinding owner = target instanceof ITypeBinding type ? type : Openers.owner(target);
      if (owner == null) {
        continue;
      }
      switch (Openers.way(target, project.originOf(owner.getErasure()))) {
        case GLASSBOX -> {
          Session main = project.sessionFor(owner.getErasure());
          if (main != null) {
            Session shared = others.computeIfAbsent(topLevelKey(owner.getErasure()), k -> main);
            Openers.openWithGlassBox(shared, target, project);
          }
        }
        case GLASSBOX_FOR -> glassBoxFor.add(target);
        case NONE -> {}
      }
    }
    if (!glassBoxFor.isEmpty()) {
      // Targets sharing a declaring type (the member and the non-public classes around it) are
      // merged into one declaration; writing one per target would duplicate or overwrite it.
      Openers.openWithGlassBoxFor(
          session, rewrite.anchor(), glassBoxFor, rewrite.receiver(), project.policy());
    }
    List<Change> changes = new ArrayList<>();
    TextEdit edit = session.edit();
    changes.add(new Change(unit, edit));
    others.values().forEach(other -> changes.add(new Change(other.unit(), other.edit())));
    return List.of(
        new Fix(
            reflectionLabel(describe(rewrite.targets().get(0))),
            changes,
            session.placeholders(edit)));
  }

  /**
   * The fix for a {@code @GlassBox} or {@code @GlassBoxFor} at a place that lacks attributes its
   * accepted conflicts or the project's policy require (GB0110, GB0112, GB0113): appends each
   * missing one as an empty value the author has to fill, and names it as a short-form reason.
   * Never invents a value. On {@code @GlassBoxFor} the reason is {@code reason}; it has no {@code
   * until}.
   *
   * @param unit the unit, parsed with bindings
   * @param offset a place inside the annotation
   * @param policy the project's policy
   * @return the fix, empty if nothing is missing; a declared but blank attribute is left to its
   *     error
   */
  public static List<Fix> forMissingAttributes(CompilationUnit unit, int offset, Policy policy) {
    Annotation annotation = null;
    for (ASTNode node = NodeFinder.perform(unit, offset, 0);
        node != null && annotation == null;
        node = node.getParent()) {
      if (node instanceof Annotation found) {
        annotation = found;
      }
    }
    boolean glassBoxFor = annotation != null && Openers.isGlassBoxFor(annotation);
    if (annotation == null || !glassBoxFor && !Openers.isGlassBox(annotation)) {
      return List.of();
    }
    Map<String, Expression> declared = new LinkedHashMap<>();
    if (annotation instanceof SingleMemberAnnotation single) {
      declared.put("value", single.getValue());
    } else if (annotation instanceof NormalAnnotation normal) {
      for (Object item : normal.values()) {
        MemberValuePair pair = (MemberValuePair) item;
        declared.put(pair.getName().getIdentifier(), pair.getValue());
      }
    }
    Expression accept = declared.get("accept");
    boolean accepts =
        accept != null
            && !(accept instanceof ArrayInitializer array && array.expressions().isEmpty());
    List<String> missing = new ArrayList<>();
    List<String> required =
        glassBoxFor
            ? OpeningSuggestions.requiredAttributesForGlassBoxFor()
            : OpeningSuggestions.requiredAttributes(policy, accepts);
    for (String attribute : required) {
      String name = !glassBoxFor ? attribute : attribute.equals("value") ? "reason" : null;
      if (name != null && !declared.containsKey(name)) {
        missing.add(name);
      }
    }
    if (missing.isEmpty()) {
      return List.of();
    }
    // Where the attributes go: after the last one, or into the parentheses that are added.
    int end = annotation.getStartPosition() + annotation.getLength();
    String before = ", ";
    String after = "";
    int at = end;
    int shift = 0;
    MultiTextEdit edit = new MultiTextEdit();
    if (annotation instanceof MarkerAnnotation) {
      before = "(";
      after = ")";
    } else if (annotation instanceof SingleMemberAnnotation single) {
      edit.addChild(new InsertEdit(single.getValue().getStartPosition(), "value = "));
      shift = "value = ".length();
      at = single.getValue().getStartPosition() + single.getValue().getLength();
    } else if (declared.isEmpty()) {
      // @GlassBox(): into the parentheses.
      before = "";
      at = end - 1;
    } else {
      Expression last = new ArrayList<>(declared.values()).get(declared.size() - 1);
      at = last.getStartPosition() + last.getLength();
    }
    // The reason alone on a bare annotation is the short form, as IntelliJ writes it.
    boolean shortForm = !glassBoxFor && declared.isEmpty() && missing.equals(List.of("value"));
    StringBuilder text = new StringBuilder(before);
    List<Integer> placeholders = new ArrayList<>();
    for (String name : missing) {
      if (text.length() > before.length()) {
        text.append(", ");
      }
      if (!shortForm) {
        text.append(name).append(" = ");
      }
      text.append('"');
      placeholders.add(at + shift + text.length());
      text.append('"');
    }
    edit.addChild(new InsertEdit(at, text.append(after).toString()));
    return List.of(new Fix(ADD_MISSING_ATTRIBUTES, List.of(new Change(unit, edit)), placeholders));
  }

  /**
   * The optional fix on an element that {@code @GlassBox} opens: add {@code @GlassBoxAudit} with
   * the lowest risk and an empty ticket to fill, the caret in the ticket. Only offered in the
   * element's header (its annotations, modifiers, type and name), never inside its body, and never
   * where it has an audit annotation already. Never applied automatically.
   *
   * @param unit the unit, parsed with bindings
   * @param source its source text
   * @param offset a place in the element's header
   * @return the fix, empty where nothing applies
   */
  public static List<Fix> forAudit(CompilationUnit unit, String source, int offset) {
    BodyDeclaration declaration = null;
    for (ASTNode node = NodeFinder.perform(unit, offset, 0);
        node != null && declaration == null;
        node = node.getParent()) {
      if (node instanceof BodyDeclaration found) {
        declaration = found;
      }
    }
    if (declaration == null || !inHeader(declaration, source, offset)) {
      return List.of();
    }
    boolean opened = false;
    for (Object modifier : declaration.modifiers()) {
      if (modifier instanceof Annotation annotation) {
        if (annotation.getTypeName().getFullyQualifiedName().endsWith("GlassBoxAudit")) {
          return List.of();
        }
        opened |= Openers.isGlassBox(annotation);
      }
    }
    if (!opened) {
      return List.of();
    }
    Session session = new Session(unit, source);
    session.annotate(declaration, OpeningSuggestions.audit(session.typeName(GLASSBOX_AUDIT)));
    TextEdit edit = session.edit();
    return List.of(new Fix(ADD_AUDIT, List.of(new Change(unit, edit)), session.placeholders(edit)));
  }

  /** Whether {@code offset} is before the body of a method or type, anywhere in a field. */
  private static boolean inHeader(BodyDeclaration declaration, String source, int offset) {
    int start = declaration.getStartPosition();
    int end = start + declaration.getLength();
    if (offset < start || offset > end) {
      return false;
    }
    if (declaration instanceof FieldDeclaration) {
      return true;
    }
    int body;
    if (declaration instanceof MethodDeclaration method) {
      body = method.getBody() == null ? end : method.getBody().getStartPosition();
    } else if (declaration instanceof AbstractTypeDeclaration type) {
      // The first brace after the name: the ones in the annotations' arguments come before it.
      body = source.indexOf('{', type.getName().getStartPosition() + type.getName().getLength());
    } else {
      return true;
    }
    return body < 0 || offset <= body;
  }

  /**
   * The qualified name of the top-level type around {@code type}: a key stable across sessions of
   * the same unit, unlike the {@code CompilationUnit} a project may hand out a fresh one of.
   */
  private static String topLevelKey(ITypeBinding type) {
    ITypeBinding top = type;
    while (top.getDeclaringClass() != null) {
      top = top.getDeclaringClass();
    }
    return top.getQualifiedName();
  }

  private static @Nullable IBinding bindingAt(@Nullable ASTNode node) {
    // The type name of new X(...) means the constructor.
    for (ASTNode current = node; current != null; current = current.getParent()) {
      if (current instanceof org.eclipse.jdt.core.dom.ClassInstanceCreation creation) {
        if (creation.getType() != null && isInside(node, creation.getType())) {
          return creation.resolveConstructorBinding();
        }
        break;
      }
      if (!(current instanceof Name) && !(current instanceof Type)) {
        break;
      }
    }
    for (ASTNode current = node; current != null; current = current.getParent()) {
      if (current instanceof SimpleName name) {
        IBinding binding = name.resolveBinding();
        if (binding != null) {
          return binding;
        }
      }
      if (current instanceof org.eclipse.jdt.core.dom.ClassInstanceCreation creation) {
        return creation.resolveConstructorBinding();
      }
      if (current instanceof Type type) {
        return type.resolveBinding();
      }
      if (current instanceof Name) {
        continue;
      }
      return null;
    }
    return null;
  }

  private static boolean isInside(@Nullable ASTNode node, ASTNode ancestor) {
    for (ASTNode current = node; current != null; current = current.getParent()) {
      if (current == ancestor) {
        return true;
      }
    }
    return false;
  }

  /** The label of the reflection rewrite for a target as {@link #describe} names it. */
  static String reflectionLabel(String target) {
    return "Replace reflection with direct access to " + target + " (GlassBox)";
  }

  static String describe(IBinding target) {
    ITypeBinding owner = target instanceof ITypeBinding type ? type : Openers.owner(target);
    String ownerName = owner == null ? "" : owner.getErasure().getName();
    if (target instanceof ITypeBinding) {
      return "'" + ownerName + "'";
    }
    return "'"
        + ownerName
        + "."
        + target.getName()
        + (target instanceof IMethodBinding ? "()" : "")
        + "'";
  }
}
