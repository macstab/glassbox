/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.netbeans;

import java.awt.event.ActionListener;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

import javax.swing.Icon;
import javax.swing.JComponent;

import org.openide.awt.Notification;
import org.openide.awt.NotificationDisplayer;

/**
 * Test-only {@link NotificationDisplayer}, registered through {@code META-INF/services}: records
 * the notifications instead of showing them.
 */
public final class RecordingNotifications extends NotificationDisplayer {

  /** One notification: its title, its text or its component, and whether it was cleared. */
  static final class Shown extends Notification {
    final String title;
    final String text;
    final JComponent details;
    volatile boolean cleared;

    Shown(String title, String text, JComponent details) {
      this.title = title;
      this.text = text;
      this.details = details;
    }

    @Override
    public void clear() {
      cleared = true;
    }
  }

  static final List<Shown> SHOWN = new CopyOnWriteArrayList<>();

  /** Whether {@code notify} answers {@code null} instead of the notification. */
  static volatile boolean answerNull;

  static void clear() {
    SHOWN.clear();
    answerNull = false;
  }

  @Override
  public Notification notify(
      String title,
      Icon icon,
      String detailsText,
      ActionListener detailsAction,
      Priority priority) {
    return record(new Shown(title, detailsText, null));
  }

  @Override
  public Notification notify(
      String title,
      Icon icon,
      JComponent balloonDetails,
      JComponent popupDetails,
      Priority priority) {
    return record(new Shown(title, null, balloonDetails));
  }

  private static Notification record(Shown shown) {
    SHOWN.add(shown);
    return answerNull ? null : shown;
  }
}
