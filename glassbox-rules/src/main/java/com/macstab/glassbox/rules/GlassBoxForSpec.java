/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.rules;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;

/**
 * The parsed attributes of a {@code @GlassBoxFor} declaration.
 *
 * <p>Raw values come from the source scan: {@code String}, {@code Boolean} or {@code List<String>};
 * enum constants are given by their name. Missing attributes take the annotation defaults.
 *
 * @param methods regular expressions on method names
 * @param fields regular expressions on field names
 * @param constructors regular expressions on constructor parameter lists such as {@code
 *     (java.lang.String, int)}
 * @param types regular expressions on the simple names of direct nested types
 * @param inherited whether members of superclasses in the same library are opened as well
 * @param visibility how far the members are opened
 * @param allow the access kinds the declaring test class may use, empty for all
 * @param deny the access kinds the declaring test class must not use
 * @param reason why the test needs access, may be empty
 * @param accept the accepted conflicts
 */
public record GlassBoxForSpec(
    List<Pattern> methods,
    List<Pattern> fields,
    List<Pattern> constructors,
    List<Pattern> types,
    boolean inherited,
    Visibility visibility,
    Set<AccessKind> allow,
    Set<AccessKind> deny,
    String reason,
    Set<ConflictKind> accept) {

  /** Binary name of the annotation type. */
  public static final String ANNOTATION_TYPE = "com.macstab.glassbox.api.GlassBoxFor";

  /** Binary name of the container annotation for repeated declarations. */
  public static final String CONTAINER_TYPE = "com.macstab.glassbox.api.GlassBoxFor$List";

  /** Attributes that are declared, but have no effect in this release. */
  private static final List<String> NOT_SUPPORTED = List.of("mutable", "until");

  /**
   * Creates a spec, copying the collections.
   *
   * @param methods method name patterns
   * @param fields field name patterns
   * @param constructors constructor parameter-list patterns
   * @param types nested type patterns
   * @param inherited whether superclass members are opened
   * @param visibility the target visibility
   * @param allow the allowed access kinds
   * @param deny the denied access kinds
   * @param reason the reason
   * @param accept the accepted conflicts
   */
  public GlassBoxForSpec {
    methods = List.copyOf(methods);
    fields = List.copyOf(fields);
    constructors = List.copyOf(constructors);
    types = List.copyOf(types);
    allow = allow.isEmpty() ? Set.of() : Set.copyOf(EnumSet.copyOf(allow));
    deny = deny.isEmpty() ? Set.of() : Set.copyOf(EnumSet.copyOf(deny));
    accept = accept.isEmpty() ? Set.of() : Set.copyOf(EnumSet.copyOf(accept));
  }

  /**
   * Tells whether the declaration opens all declared members, because it selects none.
   *
   * @return {@code true} if all pattern lists are empty
   */
  public boolean selectsAll() {
    return methods.isEmpty() && fields.isEmpty() && constructors.isEmpty() && types.isEmpty();
  }

  /**
   * Converts the declaration to a {@link GlassBoxSpec} for the shared analyses (dispatch and
   * framework conflicts).
   *
   * @return the equivalent spec
   */
  public GlassBoxSpec asGlassBoxSpec() {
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
   * Parses raw attribute values. Invalid values are reported and replaced by the default.
   *
   * @param raw the attribute values by name
   * @param element the display name of the declaration, for diagnostics
   * @param diagnostics where problems are reported
   * @return the parsed spec
   */
  public static GlassBoxForSpec parse(Map<String, ?> raw, String element, Diagnostics diagnostics) {
    for (String name : NOT_SUPPORTED) {
      if (!list(raw, name).isEmpty() && !list(raw, name).equals(List.of(""))) {
        diagnostics.report(
            RuleId.GB0103, element, name + " is not supported by @GlassBoxFor yet; remove it");
      }
    }
    Visibility visibility = Visibility.PUBLIC;
    if (raw.get("visibility") instanceof String value) {
      Optional<Visibility> parsed = Visibility.parseTarget(value);
      if (parsed.isEmpty()) {
        diagnostics.report(
            RuleId.GB0103,
            element,
            "visibility \"" + value + "\" is invalid; use PACKAGE, PROTECTED or PUBLIC");
      }
      visibility = parsed.orElse(Visibility.PUBLIC);
    }
    String reason = raw.get("reason") instanceof String text ? text : "";
    Set<ConflictKind> accept = EnumSet.noneOf(ConflictKind.class);
    for (String value : list(raw, "accept")) {
      Optional<ConflictKind> kind = ConflictKind.parse(value);
      if (kind.isPresent()) {
        accept.add(kind.get());
      } else {
        diagnostics.report(
            RuleId.GB0103,
            element,
            "accept value \"" + value + "\" is invalid; use OVERRIDE or FRAMEWORK");
      }
    }
    if (!accept.isEmpty() && reason.isBlank()) {
      diagnostics.report(RuleId.GB0110, element, "accept requires a reason; add reason = \"...\"");
    } else if (diagnostics.policy().requires("value") && reason.isBlank()) {
      diagnostics.report(
          RuleId.GB0112,
          element,
          "the project's GlassBox policy requires a reason; add reason = \"...\"");
    }
    if (!accept.isEmpty() && !diagnostics.policy().allowAccept()) {
      diagnostics.report(RuleId.GB0104, element, "the project does not allow accepting conflicts");
      accept.clear();
    }
    return new GlassBoxForSpec(
        patterns(raw, "methods", element, diagnostics),
        patterns(raw, "fields", element, diagnostics),
        patterns(raw, "constructors", element, diagnostics),
        patterns(raw, "types", element, diagnostics),
        raw.get("inherited") instanceof Boolean inherited && inherited,
        visibility,
        kinds(raw, "allow", element, diagnostics),
        kinds(raw, "deny", element, diagnostics),
        reason,
        accept);
  }

  private static List<Pattern> patterns(
      Map<String, ?> raw, String name, String element, Diagnostics diagnostics) {
    List<Pattern> result = new ArrayList<>();
    for (String regex : list(raw, name)) {
      try {
        result.add(Pattern.compile(regex));
      } catch (PatternSyntaxException e) {
        diagnostics.report(
            RuleId.GB0105,
            element,
            name
                + " pattern \""
                + regex
                + "\" is not a valid regular expression: "
                + e.getDescription());
      }
    }
    return result;
  }

  private static Set<AccessKind> kinds(
      Map<String, ?> raw, String name, String element, Diagnostics diagnostics) {
    Set<AccessKind> kinds = EnumSet.noneOf(AccessKind.class);
    for (String value : list(raw, name)) {
      Optional<AccessKind> kind = AccessKind.parse(value);
      if (kind.isPresent()) {
        kinds.add(kind.get());
      } else {
        diagnostics.report(
            RuleId.GB0103,
            element,
            name
                + " value \""
                + value
                + "\" is invalid; use READ, WRITE, CALL, REFERENCE, NEW or EXTEND");
      }
    }
    return kinds;
  }

  private static List<String> list(Map<String, ?> raw, String name) {
    Object value = raw.get(name);
    if (value instanceof List<?> list) {
      return list.stream().map(String::valueOf).toList();
    }
    if (value instanceof String single) {
      return List.of(single);
    }
    return List.of();
  }
}
