/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.rules;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * The parsed attributes of a {@code @GlassBox} annotation.
 *
 * <p>Adapters read the raw attribute values (from bytecode or from javac) into a map and call
 * {@link #parse}. Missing attributes take the annotation defaults.
 *
 * @param reason the reason, may be empty
 * @param visibility the requested visibility
 * @param all whether all members are selected
 * @param fields whether fields are selected
 * @param methods whether methods are selected
 * @param constructors whether constructors are selected
 * @param types whether direct nested types are selected
 * @param unseal whether a sealed type's test copy drops {@code PermittedSubclasses}
 * @param access the element-level access rules
 * @param allow the allowed access kinds, empty for all
 * @param deny the denied access kinds
 * @param until the expiry version, if any
 * @param accept the accepted conflicts
 */
public record GlassBoxSpec(
    String reason,
    Visibility visibility,
    boolean all,
    boolean fields,
    boolean methods,
    boolean constructors,
    boolean types,
    boolean unseal,
    AccessRules access,
    Set<AccessKind> allow,
    Set<AccessKind> deny,
    Optional<Version> until,
    Set<ConflictKind> accept) {

  /** Binary name of the annotation type. */
  public static final String ANNOTATION_TYPE = "com.macstab.glassbox.GlassBox";

  /** JVM descriptor of the annotation type. */
  public static final String ANNOTATION_DESCRIPTOR = "Lcom/macstab/glassbox/GlassBox;";

  /**
   * Creates the spec of an opening that was requested from outside the class, by
   * {@code @GlassBoxFor}: it selects nothing itself and carries only what the dispatch and
   * framework analyses read.
   *
   * @param reason the reason
   * @param visibility the visibility the element is opened to
   * @param allow the allowed access kinds
   * @param deny the denied access kinds
   * @param accept the accepted conflicts
   * @return the spec
   */
  public static GlassBoxSpec forOpening(
      String reason,
      Visibility visibility,
      Set<AccessKind> allow,
      Set<AccessKind> deny,
      Set<ConflictKind> accept) {
    return new GlassBoxSpec(
        reason,
        visibility,
        false,
        false,
        false,
        false,
        false,
        false,
        AccessRules.UNRESTRICTED,
        allow,
        deny,
        Optional.empty(),
        accept);
  }

  /**
   * Creates a spec, copying the sets.
   *
   * @param reason the reason
   * @param visibility the requested visibility
   * @param all whether all members are selected
   * @param fields whether fields are selected
   * @param methods whether methods are selected
   * @param constructors whether constructors are selected
   * @param types whether nested types are selected
   * @param unseal whether the sealed type's test copy drops {@code PermittedSubclasses}
   * @param access the access rules
   * @param allow the allowed access kinds
   * @param deny the denied access kinds
   * @param until the expiry version
   * @param accept the accepted conflicts
   */
  public GlassBoxSpec {
    allow = allow.isEmpty() ? Set.of() : Set.copyOf(EnumSet.copyOf(allow));
    deny = deny.isEmpty() ? Set.of() : Set.copyOf(EnumSet.copyOf(deny));
    accept = accept.isEmpty() ? Set.of() : Set.copyOf(EnumSet.copyOf(accept));
  }

  /**
   * Tells whether this declaration selects members of a type.
   *
   * @return {@code true} if any of {@code all}, {@code fields}, {@code methods}, {@code
   *     constructors} or {@code types} is set
   */
  public boolean selectsMembers() {
    return all || fields || methods || constructors || types;
  }

  /**
   * Tells whether members of a kind are selected on a type declaration.
   *
   * @param kind {@link ElementKind#FIELD}, {@link ElementKind#METHOD}, {@link
   *     ElementKind#CONSTRUCTOR}, or a type kind for nested types
   * @return {@code true} if selected
   */
  public boolean selects(ElementKind kind) {
    if (all) {
      return true;
    }
    return switch (kind) {
      case FIELD -> fields;
      case METHOD -> methods;
      case CONSTRUCTOR -> constructors;
      default -> types;
    };
  }

  /**
   * Tells whether a conflict is accepted.
   *
   * @param conflict the conflict
   * @return {@code true} if listed in {@code accept}
   */
  public boolean accepts(ConflictKind conflict) {
    return accept.contains(conflict);
  }

  /**
   * Parses raw attribute values.
   *
   * <p>Values are {@code String}, {@code Boolean} or {@code List<String>}. Invalid values are
   * reported to {@code diagnostics}. An invalid value never widens what is opened or allowed, even
   * if the user lowered its rule: an invalid allow pattern matches no test class, an invalid deny
   * pattern matches every one, an invalid {@code visibility} is {@code PACKAGE}, the narrowest, and
   * an invalid access kind in {@code allow} or {@code deny} denies all kinds.
   *
   * @param raw the attribute values by attribute name
   * @param element the annotated element, for diagnostics
   * @param diagnostics where problems are reported
   * @return the parsed spec
   */
  public static GlassBoxSpec parse(
      Map<String, ?> raw, ElementInfo element, Diagnostics diagnostics) {
    Reader reader = new Reader(raw, element, diagnostics);
    Visibility visibility =
        reader
            .text("visibility")
            .map(value -> {
              Optional<Visibility> parsed = Visibility.parseTarget(value);
              if (parsed.isEmpty()) {
                diagnostics.report(
                    RuleId.GB0103,
                    element,
                    "visibility \""
                        + value
                        + "\" is invalid; use GlassBox.PACKAGE, GlassBox.PROTECTED or"
                        + " GlassBox.PUBLIC");
              }
              return parsed.orElse(Visibility.PACKAGE);
            })
            .orElse(Visibility.PUBLIC);
    Optional<Version> until =
        reader
            .text("until")
            .filter(text -> !text.isBlank())
            .flatMap(text -> {
              Optional<Version> version = Version.parse(text);
              if (version.isEmpty()) {
                diagnostics.report(
                    RuleId.GB0103,
                    element,
                    "until \"" + text + "\" is not a version such as 2.0.0 or 2.0.0-SNAPSHOT");
              }
              return version;
            });
    AccessRules access =
        new AccessRules(
            reader.patterns("testPackages", NO_TEST_CLASS),
            reader.patterns("testClasses", NO_TEST_CLASS),
            reader.patterns("denyTestPackages", EVERY_TEST_CLASS),
            reader.patterns("denyTestClasses", EVERY_TEST_CLASS));
    Set<ConflictKind> accept = reader.conflicts("accept");
    if (!accept.isEmpty() && !diagnostics.policy().allowAccept()) {
      // Dropped as GlassBoxForSpec does: a forbidden accept must suppress nothing, even if the
      // user lowered GB0104.
      diagnostics.report(
          RuleId.GB0104, element, "accept is not allowed by the project's GlassBox policy");
      accept = Set.of();
    }
    KindList allow = reader.accessKinds("allow");
    KindList deny = reader.accessKinds("deny");
    return new GlassBoxSpec(
        reader.text("value").orElse(""),
        visibility,
        reader.flag("all"),
        reader.flag("fields"),
        reader.flag("methods"),
        reader.flag("constructors"),
        reader.flag("types"),
        reader.flag("unseal"),
        access,
        allow.kinds(),
        KindList.denied(allow, deny),
        until,
        accept);
  }

  /** Stands for an invalid allow pattern: it matches no test class, so the list stays a limit. */
  private static final NamePattern NO_TEST_CLASS = NamePattern.of("(?!)");

  /** Stands for an invalid deny pattern: it matches every test class, so nothing is let through. */
  private static final NamePattern EVERY_TEST_CLASS = NamePattern.of("(?s).*");

  private static final class Reader {
    private final Map<String, ?> raw;
    private final ElementInfo element;
    private final Diagnostics diagnostics;

    Reader(Map<String, ?> raw, ElementInfo element, Diagnostics diagnostics) {
      this.raw = raw;
      this.element = element;
      this.diagnostics = diagnostics;
    }

    Optional<String> text(String name) {
      Object value = raw.get(name);
      return value instanceof String text ? Optional.of(text) : Optional.empty();
    }

    boolean flag(String name) {
      return raw.get(name) instanceof Boolean value && value;
    }

    List<String> list(String name) {
      Object value = raw.get(name);
      if (value instanceof List<?> list) {
        List<String> result = new ArrayList<>(list.size());
        for (Object item : list) {
          result.add(String.valueOf(item));
        }
        return result;
      }
      if (value instanceof String single) {
        return List.of(single);
      }
      return List.of();
    }

    PatternList patterns(String name, NamePattern onInvalid) {
      List<NamePattern> patterns = new ArrayList<>();
      for (String template : list(name)) {
        Optional<String> error = NamePattern.validate(template);
        if (error.isPresent()) {
          diagnostics.report(
              RuleId.GB0105,
              element,
              name
                  + " pattern \""
                  + template
                  + "\" is not a valid regular expression: "
                  + error.get());
          patterns.add(onInvalid);
        } else {
          patterns.add(NamePattern.of(template));
        }
      }
      return new PatternList(patterns);
    }

    KindList accessKinds(String name) {
      return KindList.read(
          list(name),
          value ->
              diagnostics.report(
                  RuleId.GB0103,
                  element,
                  name
                      + " value \""
                      + value
                      + "\" is invalid; use read, write, call, reference, new or extend"));
    }

    Set<ConflictKind> conflicts(String name) {
      Set<ConflictKind> kinds = EnumSet.noneOf(ConflictKind.class);
      for (String value : list(name)) {
        Optional<ConflictKind> kind = ConflictKind.parse(value);
        if (kind.isPresent()) {
          kinds.add(kind.get());
        } else {
          diagnostics.report(
              RuleId.GB0103,
              element,
              name
                  + " value \""
                  + value
                  + "\" is invalid; use GlassBox.OVERRIDE or"
                  + " GlassBox.FRAMEWORK");
        }
      }
      return kinds;
    }
  }
}
