/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.eclipse;

import static com.macstab.glassbox.eclipse.Fakes.fake;
import static com.macstab.glassbox.eclipse.Fakes.unexpected;
import static org.assertj.core.api.Assertions.assertThat;

import org.eclipse.core.resources.IMarker;
import org.eclipse.core.resources.IProject;
import org.junit.jupiter.api.Test;

/** A marker that is not on a file offers no rewrite. */
class ReflectionResolutionsTest {

  @Test
  void aMarkerOfAUsageThatSitsOnNoFileHasNoResolution() {
    IProject project = fake(IProject.class, (method, args) -> unexpected(method));
    IMarker marker =
        fake(
            IMarker.class,
            (method, args) ->
                switch (method) {
                  case "getAttribute" ->
                      "Reflective access to 'Calc.state'; GlassBox turns it into plain Java that"
                          + " the compiler checks";
                  case "getResource" -> project;
                  default -> unexpected(method);
                });

    assertThat(new ReflectionResolutions().getResolutions(marker)).isEmpty();
  }
}
