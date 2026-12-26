/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.rules;

import org.jspecify.annotations.Nullable;

/**
 * The words of the {@code @GlassBoxFor} checks of test code, in one place: the compiler plugin and
 * the IDE plugins build their messages from these, so the same finding reads the same everywhere.
 * Each method returns the explanation that follows {@code [RULE] element:}; {@link #format} puts
 * the parts together for callers that do not go through {@link Diagnostics}.
 */
public final class TestCodeMessages {

  /** The element of a finding that is about the annotation itself, not a declaration. */
  public static final String ANNOTATION = "@GlassBoxFor";

  private TestCodeMessages() {}

  /**
   * Formats a finding as the build prints it.
   *
   * @param rule the rule
   * @param element the element the finding is about
   * @param message the explanation, from one of the methods of this class
   * @return {@code [RULE] element: message}
   */
  public static String format(RuleId rule, String element, String message) {
    return new Diagnostic(rule, Severity.ERROR, element, message).format();
  }

  /**
   * GB0205: an attribute value is not a literal.
   *
   * @param attribute the attribute whose value is not a literal
   * @return the explanation
   */
  public static String literal(String attribute) {
    return attribute
        + " must be a literal: GlassBox reads the declarations before the tests compile";
  }

  /**
   * GB0204: the annotated variable is declared with {@code var}.
   *
   * @return the explanation
   */
  public static String declaredType() {
    return "@GlassBoxFor needs the declared type; write the type instead of var";
  }

  /**
   * GB0204: the annotated variable is not of a class type.
   *
   * @param type the declared type as written
   * @return the explanation
   */
  public static String notAClassType(String type) {
    return "@GlassBoxFor opens classes; " + type + " is not a class type";
  }

  /**
   * GB0204: the target is a JDK class.
   *
   * @param type the type's qualified name
   * @return the explanation
   */
  public static String jdkClass(String type) {
    return type + " is a JDK class; JDK classes cannot be opened";
  }

  /**
   * GB0204: the target is compiled together with the tests.
   *
   * @param type the type's qualified name
   * @return the explanation
   */
  public static String compiledWithTests(String type) {
    return type + " is compiled together with the tests; @GlassBoxFor opens library classes";
  }

  /**
   * GB0204: the target is only visible through a Java 25 {@code import module}.
   *
   * @param type the type's qualified name
   * @return the explanation
   */
  public static String viaModuleImport(String type) {
    return type
        + " is visible only through an import module declaration, which GlassBox cannot read"
        + " before the tests compile; import the type by name";
  }

  /**
   * GB0204: the target is a class of the project.
   *
   * @param type the type's qualified name
   * @return the explanation
   */
  public static String belongsToProject(String type) {
    return type + " belongs to this project; open it with @GlassBox in the main code";
  }

  /**
   * GB0204: the target is an annotation type.
   *
   * @param type the type's qualified name
   * @return the explanation
   */
  public static String annotationType(String type) {
    return type + " is an annotation type; annotation types cannot be opened";
  }

  /**
   * GB0204: the target is a local or anonymous class.
   *
   * @param type the type's qualified name
   * @return the explanation
   */
  public static String localOrAnonymous(String type) {
    return type + " is a local or anonymous class; these cannot be opened";
  }

  /**
   * GB0204: the target given by name is not on the test classpath.
   *
   * @param binaryName the name as written
   * @return the explanation
   */
  public static String notOnClasspath(String binaryName) {
    return binaryName + " is not on the test classpath";
  }

  /**
   * GB0103: a {@code @GlassBoxFor} on a test class names no target.
   *
   * @return the explanation
   */
  public static String needsTarget() {
    return "@GlassBoxFor on a test class needs type = X.class or typeName = \"...\"";
  }

  /**
   * GB0203: a pattern matches no member of the target.
   *
   * @param attribute the attribute that holds the pattern
   * @param pattern the pattern as written
   * @param target the target's simple name
   * @return the explanation
   */
  public static String patternMatchesNothing(String attribute, String pattern, String target) {
    return attribute + " pattern \"" + pattern + "\" matches nothing in " + target;
  }

  /**
   * GB0207: a pattern matches only inherited members.
   *
   * @param attribute the attribute that holds the pattern
   * @param pattern the pattern as written
   * @param target the target's simple name
   * @param superclass the simple name of the superclass that has the members, or {@code null} when
   *     the caller does not know it
   * @return the explanation
   */
  public static String patternMatchesInheritedOnly(
      String attribute, String pattern, String target, @Nullable String superclass) {
    String owner =
        superclass == null
            ? "a superclass of " + target
            : superclass + ", a superclass of " + target;
    return attribute
        + " pattern \""
        + pattern
        + "\" matches only members of "
        + owner
        + "; add inherited = true";
  }
}
