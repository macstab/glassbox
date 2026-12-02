/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.jdt.fixes;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.eclipse.jdt.core.dom.ASTNode;
import org.eclipse.jdt.core.dom.CompilationUnit;
import org.eclipse.jdt.core.dom.IBinding;
import org.eclipse.jdt.core.dom.IMethodBinding;
import org.eclipse.jdt.core.dom.ITypeBinding;
import org.eclipse.jdt.core.dom.MethodInvocation;
import org.eclipse.jdt.core.dom.Name;
import org.eclipse.jdt.core.dom.NodeFinder;
import org.eclipse.jdt.core.dom.SimpleName;
import org.eclipse.jdt.core.dom.Type;
import org.eclipse.text.edits.TextEdit;
import org.jspecify.annotations.Nullable;

import com.macstab.glassbox.rules.OpeningSuggestions;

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
   */
  public record Fix(String label, List<Change> changes) {}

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
      if (main == null || !Openers.openWithGlassBox(main, target, testClass, false)) {
        return List.of();
      }
      fixes.add(
          new Fix(
              OpeningSuggestions.openForTests(name),
              List.of(new Change(main.unit(), main.edit()))));
      Session only = testClass == null ? null : project.newSessionFor(owner.getErasure());
      if (only != null && Openers.openWithGlassBox(only, target, testClass, true)) {
        fixes.add(
            new Fix(
                OpeningSuggestions.openOnlyForTest(name, testClass),
                List.of(new Change(only.unit(), only.edit()))));
      }
      return fixes;
    }
    if (way == Openers.Way.GLASSBOX_FOR) {
      Session session = new Session(unit, source);
      if (!Openers.openWithGlassBoxForSuggested(session, node, target)) {
        return List.of();
      }
      return List.of(
          new Fix(
              OpeningSuggestions.openForThisTestClass(name),
              List.of(new Change(unit, session.edit()))));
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
            Openers.openWithGlassBox(shared, target);
          }
        }
        case GLASSBOX_FOR -> glassBoxFor.add(target);
        case NONE -> {}
      }
    }
    if (!glassBoxFor.isEmpty()) {
      // Targets sharing a declaring type (the member and the non-public classes around it) are
      // merged into one declaration; writing one per target would duplicate or overwrite it.
      Openers.openWithGlassBoxFor(session, rewrite.anchor(), glassBoxFor, rewrite.receiver());
    }
    List<Change> changes = new ArrayList<>();
    changes.add(new Change(unit, session.edit()));
    others.values().forEach(other -> changes.add(new Change(other.unit(), other.edit())));
    return List.of(
        new Fix(
            "Replace reflection with direct access to "
                + describe(rewrite.targets().get(0))
                + " (GlassBox)",
            changes));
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
