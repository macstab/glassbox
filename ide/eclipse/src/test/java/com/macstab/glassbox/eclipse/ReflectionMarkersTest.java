/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.eclipse;

import static com.macstab.glassbox.eclipse.Fakes.fake;
import static com.macstab.glassbox.eclipse.Fakes.unexpected;
import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;

import org.eclipse.core.resources.IMarker;
import org.eclipse.core.resources.IResource;
import org.eclipse.core.runtime.NullProgressMonitor;
import org.eclipse.jdt.core.ICompilationUnit;
import org.junit.jupiter.api.Test;

/** The markers of a unit that is not in the workspace, and where a marker covers a place. */
class ReflectionMarkersTest {

  private static final String REFLECTION =
      "class T { Object f() throws Exception { return A.class.getDeclaredField(\"x\"); } }";

  @Test
  void aUnitWithoutAResourceHasNoMarkersToRefreshWhateverItsSource() throws Exception {
    for (String source : new String[] {null, REFLECTION}) {
      List<String> calls = new ArrayList<>();
      ICompilationUnit unit =
          fake(
              ICompilationUnit.class,
              calls,
              (method, args) ->
                  switch (method) {
                    case "getSource" -> source;
                    case "getResource" -> null;
                    default -> unexpected(method);
                  });

      ReflectionMarkers.refresh(unit, new NullProgressMonitor());

      assertThat(calls).as("source %s", source).containsOnly("getSource", "getResource");
    }
  }

  @Test
  void aUnitWithoutAResourceIsCoveredByNoMarker() throws Exception {
    ICompilationUnit unit =
        fake(
            ICompilationUnit.class,
            (method, args) -> method.equals("getResource") ? null : unexpected(method));

    assertThat(ReflectionMarkers.covers(unit, 0)).isFalse();
  }

  @Test
  void aMarkerCoversTheOffsetsFromItsStartToItsEnd() throws Exception {
    IMarker marker =
        fake(
            IMarker.class,
            (method, args) ->
                switch ((String) args[0]) {
                  case IMarker.CHAR_START -> 10;
                  case IMarker.CHAR_END -> 20;
                  default -> unexpected(method + " " + args[0]);
                });
    IResource resource =
        fake(
            IResource.class,
            (method, args) ->
                switch (method) {
                  case "exists" -> true;
                  case "findMarkers" ->
                      ReflectionMarkers.TYPE.equals(args[0])
                          ? new IMarker[] {marker}
                          : new IMarker[0];
                  default -> unexpected(method);
                });
    ICompilationUnit unit =
        fake(
            ICompilationUnit.class,
            (method, args) -> method.equals("getResource") ? resource : unexpected(method));

    assertThat(ReflectionMarkers.covers(unit, 9)).isFalse();
    assertThat(ReflectionMarkers.covers(unit, 10)).isTrue();
    assertThat(ReflectionMarkers.covers(unit, 20)).isTrue();
    assertThat(ReflectionMarkers.covers(unit, 21)).isFalse();
  }
}
