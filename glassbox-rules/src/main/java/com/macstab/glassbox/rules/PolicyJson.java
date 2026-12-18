/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.rules;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.function.Consumer;
import java.util.logging.Logger;

import org.jspecify.annotations.Nullable;

/**
 * Reads and writes a {@link Policy} as JSON.
 *
 * <p>Build plugins write the policy to a file that is a declared input of the compile tasks; the
 * javac plugin reads it. The format is versioned with {@code "format": 1}. The project version is
 * not part of it: a version change must not invalidate a compilation. It lives in a file of its own
 * ({@link PolicyFiles#VERSION_FILE}); an older document's {@code projectVersion} is still read.
 */
public final class PolicyJson {

  private static final long FORMAT = 1;

  private static final Logger LOG = Logger.getLogger(PolicyJson.class.getName());

  private PolicyJson() {}

  /**
   * Writes a policy as a deterministic JSON document.
   *
   * @param policy the policy
   * @return the JSON document
   */
  public static String write(Policy policy) {
    Map<String, Object> root = new LinkedHashMap<>();
    root.put("format", FORMAT);
    root.put("denyTargets", policy.denyTargets().templates());
    root.put("denyMemberNames", policy.denyMemberNames().templates());
    root.put("denyMemberTypes", policy.denyMemberTypes().templates());
    Map<String, Object> access = new LinkedHashMap<>();
    access.put("testPackages", policy.access().testPackages().templates());
    access.put("testClasses", policy.access().testClasses().templates());
    access.put("denyTestPackages", policy.access().denyTestPackages().templates());
    access.put("denyTestClasses", policy.access().denyTestClasses().templates());
    root.put("access", access);
    Map<String, Object> severities = new TreeMap<>();
    policy.severities().forEach((rule, severity) -> severities.put(rule.name(), severity.name()));
    root.put("severities", severities);
    root.put("frameworkPackages", policy.frameworkPackages());
    root.put("allowAccept", policy.allowAccept());
    root.put("closeExpired", policy.closeExpired());
    root.put("requiredAttributes", policy.requiredAttributes());
    root.put("requiredAudit", policy.requiredAudit());
    root.put("moduleName", policy.moduleName());
    root.put("testSourceRoots", policy.testSourceRoots());
    return Json.write(root);
  }

  /**
   * Reads a policy like {@link #read(String, Consumer)}, logging the warning as {@code WARNING} of
   * this class's {@link Logger}.
   *
   * @param json the JSON document
   * @return the policy
   * @throws IllegalArgumentException if the document is invalid or contains an invalid pattern
   */
  public static Policy read(String json) {
    return read(json, LOG::warning);
  }

  /**
   * Reads a policy. Missing entries take their default values. The file may come from another
   * version of GlassBox: rule ids in {@code severities} and items in {@code requiredAttributes} or
   * {@code requiredAudit} this version does not know are ignored, the rest applies, and one warning
   * names everything that was ignored. (The build settings a user writes are validated strictly, by
   * {@link PolicySettings}.)
   *
   * @param json the JSON document
   * @param warnings receives at most one message per read
   * @return the policy
   * @throws IllegalArgumentException if the document is invalid, names an unknown severity, or
   *     contains an invalid pattern
   */
  public static Policy read(String json, Consumer<String> warnings) {
    List<String> ignored = new ArrayList<>();
    Map<?, ?> root = asMap(Json.parse(json), "policy");
    Object format = root.get("format");
    if (format != null && !(format instanceof Number number && number.doubleValue() == FORMAT)) {
      throw new IllegalArgumentException(
          "Unsupported GlassBox policy format " + format + "; supported is " + FORMAT);
    }
    Policy.Builder builder = Policy.builder();
    builder.denyTargets(patterns(root, "denyTargets"));
    builder.denyMemberNames(patterns(root, "denyMemberNames"));
    builder.denyMemberTypes(patterns(root, "denyMemberTypes"));
    Object accessValue = root.get("access");
    if (accessValue != null) {
      Map<?, ?> access = asMap(accessValue, "access");
      builder.access(
          new AccessRules(
              patterns(access, "testPackages"),
              patterns(access, "testClasses"),
              patterns(access, "denyTestPackages"),
              patterns(access, "denyTestClasses")));
    }
    Object severitiesValue = root.get("severities");
    if (severitiesValue != null) {
      for (Map.Entry<?, ?> entry : asMap(severitiesValue, "severities").entrySet()) {
        RuleId rule = knownRule(String.valueOf(entry.getKey()));
        if (rule == null) {
          ignored.add("rule " + entry.getKey());
        } else {
          builder.severity(
              rule, parseEnum(Severity.class, String.valueOf(entry.getValue()), "severity"));
        }
      }
    }
    if (root.containsKey("frameworkPackages")) {
      builder.frameworkPackages(strings(root, "frameworkPackages"));
    }
    if (root.get("allowAccept") instanceof Boolean allow) {
      builder.allowAccept(allow);
    }
    if (root.get("closeExpired") instanceof Boolean close) {
      builder.closeExpired(close);
    }
    builder.requiredAttributes(
        known(
            strings(root, "requiredAttributes"),
            Policy.REQUIRABLE_ATTRIBUTES,
            "required attribute",
            ignored));
    builder.requiredAudit(
        known(
            strings(root, "requiredAudit"),
            Policy.REQUIRABLE_AUDIT,
            "required audit item",
            ignored));
    if (root.get("moduleName") instanceof String module) {
      builder.moduleName(module);
    }
    // Written by builds up to 1.x; the version now lives in its own file, see PolicyFiles.
    if (root.get("projectVersion") instanceof String version) {
      builder.projectVersion(version);
    }
    if (root.containsKey("testSourceRoots")) {
      builder.testSourceRoots(strings(root, "testSourceRoots"));
    }
    if (!ignored.isEmpty()) {
      warnings.accept(
          "GlassBox policy ignores what this version does not know ("
              + String.join(", ", ignored)
              + "); the rest applies. Was policy.json written by another GlassBox version?");
    }
    return builder.build();
  }

  private static @Nullable RuleId knownRule(String id) {
    try {
      return RuleId.valueOf(id.toUpperCase(Locale.ROOT));
    } catch (IllegalArgumentException e) {
      return null;
    }
  }

  private static List<String> known(
      List<String> items, Collection<String> allowed, String what, List<String> ignored) {
    List<String> result = new ArrayList<>(items.size());
    for (String item : items) {
      if (allowed.contains(item)) {
        result.add(item);
      } else {
        ignored.add(what + " " + item);
      }
    }
    return result;
  }

  private static PatternList patterns(Map<?, ?> map, String key) {
    List<NamePattern> patterns = new ArrayList<>();
    for (String template : strings(map, key)) {
      NamePattern.validate(template)
          .ifPresent(error -> {
            throw new IllegalArgumentException(
                "Invalid pattern \"" + template + "\" in " + key + ": " + error);
          });
      patterns.add(NamePattern.of(template));
    }
    return new PatternList(patterns);
  }

  private static List<String> strings(Map<?, ?> map, String key) {
    Object value = map.get(key);
    if (value == null) {
      return List.of();
    }
    if (!(value instanceof List<?> list)) {
      throw new IllegalArgumentException(key + " must be an array of strings");
    }
    List<String> result = new ArrayList<>(list.size());
    for (Object item : list) {
      if (!(item instanceof String text)) {
        throw new IllegalArgumentException(key + " must be an array of strings");
      }
      result.add(text);
    }
    return result;
  }

  private static Map<?, ?> asMap(@Nullable Object value, String name) {
    if (value instanceof Map<?, ?> map) {
      return map;
    }
    throw new IllegalArgumentException(name + " must be a JSON object");
  }

  private static <E extends Enum<E>> E parseEnum(Class<E> type, String value, String what) {
    try {
      return Enum.valueOf(type, value.toUpperCase(Locale.ROOT));
    } catch (IllegalArgumentException e) {
      throw new IllegalArgumentException("Unknown " + what + " \"" + value + "\"", e);
    }
  }
}
