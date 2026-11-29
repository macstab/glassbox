/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.netbeans.hints;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.prefs.AbstractPreferences;
import java.util.prefs.BackingStoreException;
import java.util.prefs.Preferences;

import org.netbeans.api.editor.mimelookup.MimeRegistration;

/**
 * {@code HintTest}'s own {@code applyFix} unconditionally looks up {@code
 * MimeLookup.getLookup("text/x-java").lookup(Preferences.class)} and writes to it; outside a
 * running IDE there is none, so the tests provide this minimal in-memory one.
 */
@MimeRegistration(mimeType = "text/x-java", service = Preferences.class, position = 0)
public final class TestJavaPreferences extends AbstractPreferences {

  private final Map<String, String> values = new ConcurrentHashMap<>();
  private final Map<String, TestJavaPreferences> children = new ConcurrentHashMap<>();

  public TestJavaPreferences() {
    this(null, "");
  }

  private TestJavaPreferences(AbstractPreferences parent, String name) {
    super(parent, name);
  }

  @Override
  protected void putSpi(String key, String value) {
    values.put(key, value);
  }

  @Override
  protected String getSpi(String key) {
    return values.get(key);
  }

  @Override
  protected void removeSpi(String key) {
    values.remove(key);
  }

  @Override
  protected void removeNodeSpi() {}

  @Override
  protected String[] keysSpi() {
    return values.keySet().toArray(new String[0]);
  }

  @Override
  protected String[] childrenNamesSpi() {
    return children.keySet().toArray(new String[0]);
  }

  @Override
  protected AbstractPreferences childSpi(String name) {
    return children.computeIfAbsent(name, n -> new TestJavaPreferences(this, n));
  }

  @Override
  protected void syncSpi() throws BackingStoreException {}

  @Override
  protected void flushSpi() throws BackingStoreException {}
}
