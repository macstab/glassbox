/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.netbeans.hints;

import java.util.prefs.Preferences;

import org.netbeans.api.editor.mimelookup.MimeRegistration;
import org.netbeans.spi.editor.hints.settings.FileHintPreferences.GlobalHintPreferencesProvider;

/**
 * The hints engine needs a preferences store for {@code text/x-java} even outside a running IDE;
 * {@code HintTest} does not register one itself, so the tests provide this minimal one.
 */
@MimeRegistration(mimeType = "text/x-java", service = GlobalHintPreferencesProvider.class)
public final class TestHintPreferences implements GlobalHintPreferencesProvider {

  @Override
  public Preferences getGlobalPreferences() {
    return Preferences.userRoot().node("glassbox-netbeans-test-hint-preferences");
  }
}
