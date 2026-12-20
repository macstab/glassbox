/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.rules;

import java.util.EnumSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.function.Consumer;

/**
 * The access kinds of an {@code allow} or {@code deny} attribute and whether a value was invalid.
 *
 * <p>An invalid value is dropped from the set, but an attribute that restricts must not widen by
 * it: an {@code allow} left empty would allow every kind and a {@code deny} that lost a kind would
 * let it through. {@link #denied} turns that into denying all kinds, so the result stays closed
 * even if the user lowered the rule that reports the invalid value.
 *
 * @param kinds the valid kinds
 * @param invalid whether at least one value was not an access kind
 */
record KindList(Set<AccessKind> kinds, boolean invalid) {

  /**
   * Reads the access kinds.
   *
   * @param values the raw values
   * @param onInvalid called with each value that is not an access kind
   * @return the valid kinds and whether a value was invalid
   */
  static KindList read(List<String> values, Consumer<String> onInvalid) {
    Set<AccessKind> kinds = EnumSet.noneOf(AccessKind.class);
    boolean invalid = false;
    for (String value : values) {
      Optional<AccessKind> kind = AccessKind.parse(value);
      if (kind.isPresent()) {
        kinds.add(kind.get());
      } else {
        invalid = true;
        onInvalid.accept(value);
      }
    }
    return new KindList(kinds, invalid);
  }

  /**
   * The kinds to deny: those of {@code deny}, or all kinds if {@code deny} has an invalid value or
   * {@code allow} has only invalid values.
   *
   * @param allow the {@code allow} attribute
   * @param deny the {@code deny} attribute
   * @return the kinds to deny
   */
  static Set<AccessKind> denied(KindList allow, KindList deny) {
    return deny.invalid || (allow.invalid && allow.kinds.isEmpty())
        ? EnumSet.allOf(AccessKind.class)
        : deny.kinds;
  }
}
