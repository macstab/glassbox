/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.maven;

import java.util.ArrayList;
import java.util.List;

import org.apache.maven.plugin.logging.Log;

/** A mojo log that keeps every message as {@code "<level>: <message>"}. */
final class RecordingLog implements Log {

  final List<String> messages = new ArrayList<>();

  /** The messages of one level, without the level prefix. */
  List<String> at(String level) {
    String prefix = level + ": ";
    return messages.stream()
        .filter(message -> message.startsWith(prefix))
        .map(message -> message.substring(prefix.length()))
        .toList();
  }

  private void record(String level, CharSequence content) {
    messages.add(level + ": " + content);
  }

  @Override
  public boolean isDebugEnabled() {
    return true;
  }

  @Override
  public void debug(CharSequence content) {
    record("debug", content);
  }

  @Override
  public void debug(CharSequence content, Throwable error) {
    record("debug", content);
  }

  @Override
  public void debug(Throwable error) {
    record("debug", error.toString());
  }

  @Override
  public boolean isInfoEnabled() {
    return true;
  }

  @Override
  public void info(CharSequence content) {
    record("info", content);
  }

  @Override
  public void info(CharSequence content, Throwable error) {
    record("info", content);
  }

  @Override
  public void info(Throwable error) {
    record("info", error.toString());
  }

  @Override
  public boolean isWarnEnabled() {
    return true;
  }

  @Override
  public void warn(CharSequence content) {
    record("warn", content);
  }

  @Override
  public void warn(CharSequence content, Throwable error) {
    record("warn", content);
  }

  @Override
  public void warn(Throwable error) {
    record("warn", error.toString());
  }

  @Override
  public boolean isErrorEnabled() {
    return true;
  }

  @Override
  public void error(CharSequence content) {
    record("error", content);
  }

  @Override
  public void error(CharSequence content, Throwable error) {
    record("error", content);
  }

  @Override
  public void error(Throwable error) {
    record("error", error.toString());
  }
}
