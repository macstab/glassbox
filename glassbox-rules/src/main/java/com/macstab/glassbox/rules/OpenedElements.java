/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.rules;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import org.jspecify.annotations.Nullable;

/**
 * All elements opened for one test compilation, looked up by name.
 *
 * <p>The transformation writes them as JSON ({@link #toJson()}); the javac plugin reads them with
 * {@code access=<file>} and checks every access of the test code against them.
 */
public final class OpenedElements {

  private static final long FORMAT = 1;

  private static final Comparator<OpenedElement> ORDER =
      Comparator.comparing((OpenedElement e) -> e.element().ownerName())
          .thenComparing(e -> e.element().kind())
          .thenComparing(e -> e.element().name())
          .thenComparing(e -> e.element().descriptor());

  // Declared after ORDER, which the constructor needs.
  /** Elements without any entry. */
  public static final OpenedElements EMPTY = new OpenedElements(List.of());

  private final List<OpenedElement> elements;
  private final Map<String, OpenedElement> types = new HashMap<>();
  private final Map<String, OpenedElement> fields = new HashMap<>();
  private final Map<String, OpenedElement> methods = new HashMap<>();

  private OpenedElements(Collection<OpenedElement> elements) {
    this.elements = elements.stream().sorted(ORDER).toList();
    for (OpenedElement opened : this.elements) {
      ElementInfo element = opened.element();
      switch (element.kind()) {
        case FIELD -> fields.put(element.ownerName() + "#" + element.name(), opened);
        case METHOD, CONSTRUCTOR ->
            methods.put(element.ownerName() + "#" + element.name() + element.descriptor(), opened);
        default -> types.put(element.ownerName(), opened);
      }
    }
  }

  /**
   * Creates an index.
   *
   * @param elements the opened elements
   * @return the index
   */
  public static OpenedElements of(Collection<OpenedElement> elements) {
    return elements.isEmpty() ? EMPTY : new OpenedElements(elements);
  }

  /**
   * Combines several indexes, for example the opened main classes and the opened libraries.
   *
   * @param parts the indexes
   * @return the combined index
   */
  public static OpenedElements merge(Collection<OpenedElements> parts) {
    List<OpenedElement> all = new ArrayList<>();
    parts.forEach(part -> all.addAll(part.elements));
    return of(all);
  }

  /**
   * Returns all elements in a stable order.
   *
   * @return the elements
   */
  public List<OpenedElement> all() {
    return elements;
  }

  /**
   * Tells whether nothing was opened.
   *
   * @return {@code true} without elements
   */
  public boolean isEmpty() {
    return elements.isEmpty();
  }

  /**
   * Finds an opened type.
   *
   * @param binaryName the binary name, for example {@code com.acme.Outer$Inner}
   * @return the opened type, or empty
   */
  public Optional<OpenedElement> type(String binaryName) {
    return Optional.ofNullable(types.get(binaryName));
  }

  /**
   * Finds an opened field.
   *
   * @param owner the binary name of the declaring type
   * @param name the field name
   * @return the opened field, or empty
   */
  public Optional<OpenedElement> field(String owner, String name) {
    return Optional.ofNullable(fields.get(owner + "#" + name));
  }

  /**
   * Finds an opened method or constructor.
   *
   * @param owner the binary name of the declaring type
   * @param name the method name, {@code <init>} for constructors
   * @param descriptor the JVM descriptor
   * @return the opened method, or empty
   */
  public Optional<OpenedElement> method(String owner, String name, String descriptor) {
    return Optional.ofNullable(methods.get(owner + "#" + name + descriptor));
  }

  /**
   * Writes the elements as deterministic JSON.
   *
   * @return the JSON document
   */
  public String toJson() {
    Map<String, Object> root = new LinkedHashMap<>();
    root.put("format", FORMAT);
    List<Object> entries = new ArrayList<>();
    for (OpenedElement opened : elements) {
      ElementInfo element = opened.element();
      Map<String, Object> entry = new LinkedHashMap<>();
      entry.put("kind", element.kind().name());
      entry.put("owner", element.ownerName());
      entry.put("name", element.name());
      entry.put("descriptor", element.descriptor());
      entry.put("from", element.visibility().name());
      entry.put("to", opened.target().name());
      entry.put("ownerKind", element.ownerKind() == null ? null : element.ownerKind().name());
      entry.put("flags", element.flags().stream().map(Enum::name).sorted().toList());
      entry.put("origin", opened.origin().name());
      Map<String, Object> access = new LinkedHashMap<>();
      access.put("testPackages", opened.access().testPackages().templates());
      access.put("testClasses", opened.access().testClasses().templates());
      access.put("denyTestPackages", opened.access().denyTestPackages().templates());
      access.put("denyTestClasses", opened.access().denyTestClasses().templates());
      entry.put("access", access);
      entry.put("allow", names(opened.allow()));
      entry.put("deny", names(opened.deny()));
      List<Object> grants = new ArrayList<>();
      for (OpenedElement.Grant grant : opened.grants()) {
        Map<String, Object> value = new LinkedHashMap<>();
        value.put("testClass", grant.testClass());
        value.put("allow", names(grant.allow()));
        value.put("deny", names(grant.deny()));
        grants.add(value);
      }
      entry.put("grants", grants);
      entry.put("accept", opened.accept().stream().sorted().map(Enum::name).toList());
      entries.add(entry);
    }
    root.put("elements", entries);
    return Json.write(root);
  }

  /**
   * Reads elements written by {@link #toJson()}.
   *
   * @param json the JSON document
   * @return the elements
   * @throws IllegalArgumentException if the document is invalid
   */
  public static OpenedElements read(String json) {
    Map<?, ?> root = map(Json.parse(json), "opened elements");
    Object format = root.get("format");
    if (!Long.valueOf(FORMAT).equals(format)) {
      throw new IllegalArgumentException(
          "Unsupported GlassBox access format " + format + "; supported is " + FORMAT);
    }
    List<OpenedElement> result = new ArrayList<>();
    for (Object item : list(root.get("elements"), "elements")) {
      Map<?, ?> entry = map(item, "element");
      Set<ElementInfo.Flag> flags = EnumSet.noneOf(ElementInfo.Flag.class);
      for (Object flag : list(entry.get("flags"), "flags")) {
        flags.add(ElementInfo.Flag.valueOf(String.valueOf(flag)));
      }
      Object ownerKind = entry.get("ownerKind");
      ElementInfo element =
          new ElementInfo(
              ElementKind.valueOf(text(entry, "kind")),
              text(entry, "owner"),
              text(entry, "name"),
              text(entry, "descriptor"),
              Visibility.valueOf(text(entry, "from")),
              ownerKind == null ? null : ElementKind.valueOf(String.valueOf(ownerKind)),
              flags);
      Map<?, ?> access = map(entry.get("access"), "access");
      List<OpenedElement.Grant> grants = new ArrayList<>();
      for (Object value : list(entry.get("grants"), "grants")) {
        Map<?, ?> grant = map(value, "grant");
        grants.add(
            new OpenedElement.Grant(
                text(grant, "testClass"), kinds(grant.get("allow")), kinds(grant.get("deny"))));
      }
      result.add(
          new OpenedElement(
              element,
              Visibility.valueOf(text(entry, "to")),
              OpenedElement.Origin.valueOf(text(entry, "origin")),
              new AccessRules(
                  patterns(access.get("testPackages")),
                  patterns(access.get("testClasses")),
                  patterns(access.get("denyTestPackages")),
                  patterns(access.get("denyTestClasses"))),
              kinds(entry.get("allow")),
              kinds(entry.get("deny")),
              grants,
              conflicts(entry.get("accept"))));
    }
    return of(result);
  }

  private static List<String> names(Set<AccessKind> kinds) {
    return kinds.stream().sorted().map(kind -> kind.name().toLowerCase(Locale.ROOT)).toList();
  }

  private static Set<AccessKind> kinds(@Nullable Object value) {
    Set<AccessKind> kinds = EnumSet.noneOf(AccessKind.class);
    for (Object item : list(value, "access kinds")) {
      kinds.add(
          AccessKind.parse(String.valueOf(item))
              .orElseThrow(() -> new IllegalArgumentException("Unknown access kind " + item)));
    }
    return kinds;
  }

  private static Set<ConflictKind> conflicts(@Nullable Object value) {
    Set<ConflictKind> kinds = EnumSet.noneOf(ConflictKind.class);
    for (Object item : list(value, "accept")) {
      kinds.add(
          ConflictKind.parse(String.valueOf(item))
              .orElseThrow(() -> new IllegalArgumentException("Unknown conflict " + item)));
    }
    return kinds;
  }

  private static PatternList patterns(@Nullable Object value) {
    return PatternList.of(list(value, "patterns").stream().map(String::valueOf).toList());
  }

  private static String text(Map<?, ?> map, String key) {
    if (map.get(key) instanceof String text) {
      return text;
    }
    throw new IllegalArgumentException(key + " must be a string");
  }

  private static List<?> list(@Nullable Object value, String name) {
    if (value == null) {
      return List.of();
    }
    if (value instanceof List<?> list) {
      return list;
    }
    throw new IllegalArgumentException(name + " must be a JSON array");
  }

  private static Map<?, ?> map(@Nullable Object value, String name) {
    if (value instanceof Map<?, ?> map) {
      return map;
    }
    throw new IllegalArgumentException(name + " must be a JSON object");
  }
}
