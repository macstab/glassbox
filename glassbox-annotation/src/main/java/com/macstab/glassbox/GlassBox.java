/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Makes the annotated element accessible to tests, for test compilation and test execution only.
 *
 * <p>The GlassBox build plugins copy the compiled main classes into a separate directory, widen the
 * access flags of every annotated element there and put that directory on the test classpaths
 * instead of the original classes. Production bytecode, the main jar and every published artifact
 * stay byte-identical to a build without GlassBox.
 *
 * <pre>{@code
 * class PriceCalculator {
 *     @GlassBox("discount rules are tested in isolation")
 *     private BigDecimal applyDiscount(BigDecimal price) { ... }
 * }
 * }</pre>
 *
 * <h2>Supported targets</h2>
 *
 * <ul>
 *   <li>classes, records, enums and nested classes of any visibility,
 *   <li>fields, methods and constructors of those types,
 *   <li>record components (the backing field is opened; the accessor is public already).
 * </ul>
 *
 * <p>Interfaces and annotation types can be opened too, with their members, including private
 * interface methods; a member of an interface becomes {@code public}, the only other access a class
 * file allows there. Enum constructors and local or anonymous classes are rejected at compile time
 * by the GlassBox javac plugin.
 *
 * <h2>Attribute types</h2>
 *
 * <p>All attributes are primitives, {@code String} or {@code String[]}. The annotation is stored in
 * the published class files ({@link RetentionPolicy#CLASS}); enum or {@code Class} attributes would
 * make javac warn in downstream projects that compile against those class files without this
 * artifact. The constants on this type give enum-like usage, for example {@code visibility =
 * GlassBox.PACKAGE}. Invalid values are compile errors.
 *
 * <p>Everything written into this annotation is readable in the published bytecode. Put risk
 * ratings and ticket ids into {@link GlassBoxAudit}, which is never stored in class files.
 *
 * @see GlassBoxAudit
 */
@Documented
@Retention(RetentionPolicy.CLASS)
@Target({
  ElementType.TYPE,
  ElementType.FIELD,
  ElementType.METHOD,
  ElementType.CONSTRUCTOR,
  ElementType.RECORD_COMPONENT
})
public @interface GlassBox {

  /** Visibility value: package-private. Tests in the same package can access the element. */
  String PACKAGE = "package";

  /** Visibility value: {@code protected}. Tests in the same package or in a subclass. */
  String PROTECTED = "protected";

  /** Visibility value: {@code public}. Every test, subject to the access rules. */
  String PUBLIC = "public";

  /** Access kind: reading a field. */
  String READ = "read";

  /** Access kind: writing a field. */
  String WRITE = "write";

  /** Access kind: calling a method. */
  String CALL = "call";

  /** Access kind: a method reference such as {@code calculator::applyDiscount}. */
  String REFERENCE = "reference";

  /** Access kind: creating an instance with {@code new}. */
  String NEW = "new";

  /** Access kind: extending an opened type. */
  String EXTEND = "extend";

  /** Accepted conflict: a subclass overrides the method once it is opened. */
  String OVERRIDE = "override";

  /** Accepted conflict: the element or its class carries an annotation of a known framework. */
  String FRAMEWORK = "framework";

  /**
   * Why tests need access to this element. Shown in the GlassBox report.
   *
   * <p>The text is stored in the published class files.
   *
   * <p>A reason is required: a missing or blank one fails the build (GB0112, GB0110 with {@code
   * accept}); the default only keeps the annotation compilable without the GlassBox plugins.
   *
   * @return the reason
   */
  String value() default "";

  /**
   * How far the element is opened: {@link #PACKAGE}, {@link #PROTECTED} or {@link #PUBLIC}.
   *
   * <p>Opening only goes up. A value that does not widen the current visibility is reported as a
   * no-op. Top-level classes cannot be {@link #PROTECTED}.
   *
   * @return the visibility for tests
   */
  String visibility() default PUBLIC;

  /**
   * On a type: also open all declared fields, methods, constructors and direct nested types.
   *
   * <p>Not recursive. Synthetic members, bridges, lambda bodies, static initializers and enum
   * constructors are never opened.
   *
   * @return whether all members are opened
   */
  boolean all() default false;

  /**
   * On a type: also open all declared fields.
   *
   * @return whether the fields are opened
   */
  boolean fields() default false;

  /**
   * On a type: also open all declared methods.
   *
   * @return whether the methods are opened
   */
  boolean methods() default false;

  /**
   * On a type: also open all declared constructors.
   *
   * @return whether the constructors are opened
   */
  boolean constructors() default false;

  /**
   * On a type: also open all direct nested types.
   *
   * @return whether the direct nested types are opened
   */
  boolean types() default false;

  /**
   * On a sealed class or interface: lets tests extend or implement it. The test copy drops the
   * {@code permits} list; the published class stays sealed. Tests that switch over the type need a
   * {@code default} branch then, because the type is no longer sealed for them.
   *
   * @return whether the type is unsealed for tests
   */
  boolean unseal() default false;

  /**
   * Regular expressions for the packages of test classes that may use this element.
   *
   * <p>Full match. Placeholders: {@code {package}}, {@code {class}}, {@code {outer}}, {@code
   * {fqcn}}, {@code {member}}, {@code {module}}. An empty list does not restrict.
   *
   * @return allowed test packages
   */
  String[] testPackages() default {};

  /**
   * Regular expressions for the simple names of test classes that may use this element.
   *
   * <p>Full match, same placeholders as {@link #testPackages()}. {@code "{outer}Test"} allows only
   * the test of the outermost class (for a top-level class, {@code "{class}Test"} is the same).
   *
   * @return allowed test classes
   */
  String[] testClasses() default {};

  /**
   * Regular expressions for test packages that must not use this element. Deny wins over allow.
   *
   * @return denied test packages
   */
  String[] denyTestPackages() default {};

  /**
   * Regular expressions for test class names that must not use this element. Deny wins over allow.
   *
   * @return denied test classes
   */
  String[] denyTestClasses() default {};

  /**
   * Access kinds tests may use, for example {@code {GlassBox.READ}} for a field. Empty means all.
   *
   * @return allowed access kinds
   */
  String[] allow() default {};

  /**
   * Access kinds tests must not use. Deny wins over allow.
   *
   * @return denied access kinds
   */
  String[] deny() default {};

  /**
   * The project version from which this element must no longer be opened, for example {@code
   * "2.0.0"}.
   *
   * <p>Compared with the project version using semantic versioning; {@code 2.0.0-SNAPSHOT} is lower
   * than {@code 2.0.0}. {@code until} itself is one or more numeric segments separated by dots,
   * missing ones counting as 0 ({@code 2.0} equals {@code 2.0.0}), with an optional {@code
   * -pre-release} and {@code +build} metadata; anything else is {@code GB0103}. A project version
   * that is no semantic version is read leniently: {@code 6.4.0.CR1} or {@code 6.4.0.RC2} is lower
   * than {@code 6.4.0}, and {@code 6.4.0.Final} equals {@code 6.4.0}. A project version that does
   * not start with a number (for example {@code unspecified}) cannot be compared; the build warns
   * ({@code GB0502}) that {@code until} is not checked.
   *
   * @return the expiry version, or an empty string
   */
  String until() default "";

  /**
   * Conflicts that are accepted for this element: {@link #OVERRIDE} or {@link #FRAMEWORK}.
   *
   * <p>Requires a reason in {@link #value()}.
   *
   * @return accepted conflicts
   */
  String[] accept() default {};
}
