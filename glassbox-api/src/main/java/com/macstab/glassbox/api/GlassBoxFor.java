/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.api;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Repeatable;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Opens members of a class you cannot annotate, such as a third-party library class or generated
 * code, for the test class that declares this annotation.
 *
 * <pre>{@code
 * class PaymentServiceTest {
 *     @GlassBoxFor(
 *         methods = { "setEndpoint", "reset.*" },
 *         fields = "retryCount",
 *         reason = "the retry policy is only observable through the endpoint and the counter")
 *     private PaymentClient client = new PaymentClient();
 *
 *     @Test void retriesOnTimeout() {
 *         client.setEndpoint(wireMock.baseUrl());   // private in the library
 *         assertThat(client.retryCount).isZero();
 *     }
 * }
 * }</pre>
 *
 * <h2>Where it goes</h2>
 *
 * <ul>
 *   <li>On a field, local variable or parameter: the declared type is opened.
 *   <li>On a test class with {@link #type()} or {@link #typeName()}: for static members,
 *       constructors and private nested types. Repeatable.
 * </ul>
 *
 * <h2>What is opened</h2>
 *
 * <p>Without any of {@link #methods()}, {@link #fields()}, {@link #constructors()} or {@link
 * #types()}, all declared members of the type are opened. Synthetic members, bridges, lambda
 * bodies, static initializers and enum constructors are never opened. Members of superclasses are
 * only opened with {@link #inherited()}.
 *
 * <h2>Rules</h2>
 *
 * <ul>
 *   <li>Only test classes that declare {@code @GlassBoxFor} for a type, their nested classes and
 *       their subclasses may use its opened members. The GlassBox javac plugin reports any other
 *       access as a compile error.
 *   <li>Attribute values must be literals: declarations are collected by parsing the test sources
 *       before they are compiled.
 *   <li>Regular expressions always match the whole name.
 * </ul>
 */
@Documented
@Retention(RetentionPolicy.CLASS)
@Target({ElementType.FIELD, ElementType.LOCAL_VARIABLE, ElementType.PARAMETER, ElementType.TYPE})
@Repeatable(GlassBoxFor.List.class)
public @interface GlassBoxFor {

  /**
   * On a test class: the type to open. Ignored on fields, variables and parameters.
   *
   * @return the type to open, or {@code void.class}
   */
  Class<?> type() default void.class;

  /**
   * On a test class: the binary name of a type without a usable class literal, for example {@code
   * "com.acme.sdk.Client$Session"}.
   *
   * @return the binary type name, or an empty string
   */
  String typeName() default "";

  /**
   * Regular expressions on method names.
   *
   * @return method name patterns
   */
  String[] methods() default {};

  /**
   * Regular expressions on field names.
   *
   * @return field name patterns
   */
  String[] fields() default {};

  /**
   * Regular expressions on constructor parameter lists, for example {@code
   * "\\(java\\.lang\\.String, int\\)"}.
   *
   * @return constructor patterns
   */
  String[] constructors() default {};

  /**
   * Regular expressions on the simple names of direct nested types.
   *
   * @return nested type patterns
   */
  String[] types() default {};

  /**
   * Also open members of superclasses that belong to the same library.
   *
   * @return whether superclass members are opened
   */
  boolean inherited() default false;

  /**
   * How far the members are opened.
   *
   * @return the visibility for tests
   */
  Visibility visibility() default Visibility.PUBLIC;

  /**
   * Regular expressions on instance field names whose {@code final} modifier is removed in the test
   * copy, so tests can assign them.
   *
   * @return mutable field patterns
   */
  String[] mutable() default {};

  /**
   * Access kinds this test class may use. Empty means all.
   *
   * @return allowed access kinds
   */
  Access[] allow() default {};

  /**
   * Access kinds this test class must not use. Deny wins over allow.
   *
   * @return denied access kinds
   */
  Access[] deny() default {};

  /**
   * Replace a dependency-injection proxy in the annotated field by its target before the test runs.
   * A field that does not hold a proxy is left alone.
   *
   * @return whether proxies are unwrapped
   */
  boolean unwrap() default true;

  /**
   * Why the test needs access. Required: a missing or blank reason fails the build (GB0112, GB0110
   * with {@code accept}).
   *
   * @return the reason
   */
  String reason() default "";

  /**
   * The risk level.
   *
   * @return the risk level
   */
  Risk risk() default Risk.UNRATED;

  /**
   * A ticket id for traceability.
   *
   * @return the ticket id, or an empty string
   */
  String ticket() default "";

  /**
   * The project version from which this declaration is no longer allowed.
   *
   * @return the expiry version, or an empty string
   */
  String until() default "";

  /**
   * Conflicts accepted for this declaration. Requires a {@link #reason()}.
   *
   * @return accepted conflicts
   */
  Conflict[] accept() default {};

  /** Container for repeated {@link GlassBoxFor} declarations on a test class. */
  @Documented
  @Retention(RetentionPolicy.CLASS)
  @Target(ElementType.TYPE)
  @interface List {
    /**
     * The repeated declarations.
     *
     * @return the declarations
     */
    GlassBoxFor[] value();
  }
}
