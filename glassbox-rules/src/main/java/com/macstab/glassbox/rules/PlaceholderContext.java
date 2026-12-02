/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.rules;

/**
 * Values for the placeholders in access-rule patterns.
 *
 * @param packageName value of {@code {package}}
 * @param className value of {@code {class}}
 * @param outerName value of {@code {outer}}
 * @param fqcn value of {@code {fqcn}}
 * @param memberName value of {@code {member}}
 * @param moduleName value of {@code {module}}
 */
public record PlaceholderContext(
    String packageName,
    String className,
    String outerName,
    String fqcn,
    String memberName,
    String moduleName) {

  /**
   * Builds the context for an element.
   *
   * @param element the element whose rules are evaluated
   * @param moduleName the Gradle project or Maven artifact name
   * @return the placeholder values
   */
  public static PlaceholderContext of(ElementInfo element, String moduleName) {
    return new PlaceholderContext(
        element.packageName(),
        element.ownerSimpleName(),
        element.outerSimpleName(),
        Names.sourceName(element.ownerName()),
        element.name(),
        moduleName);
  }
}
