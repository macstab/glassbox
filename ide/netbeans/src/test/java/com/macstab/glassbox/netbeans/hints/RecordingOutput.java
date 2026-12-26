/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.netbeans.hints;

import java.io.IOException;
import java.io.Reader;
import java.io.StringReader;
import java.io.StringWriter;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

import org.openide.windows.IOProvider;
import org.openide.windows.InputOutput;
import org.openide.windows.OutputListener;
import org.openide.windows.OutputWriter;

/**
 * Test-only Output window, registered through {@code META-INF/services}: records the lines written
 * to it, with the listener of each, in place of the console the default {@link IOProvider} writes
 * to.
 */
public final class RecordingOutput extends IOProvider {

  /** One line of output. */
  record Line(String text, OutputListener listener) {}

  /** Every line written since the last {@link #clear}. */
  static final List<Line> LINES = new CopyOnWriteArrayList<>();

  /** Whether resetting the output fails, as when the Output window is gone. */
  static volatile boolean failReset;

  static void clear() {
    LINES.clear();
    failReset = false;
  }

  @Override
  public InputOutput getIO(String name, boolean newIO) {
    return new Io();
  }

  @Override
  public OutputWriter getStdOut() {
    return new Writer();
  }

  /** An {@link OutputWriter} that records into {@link #LINES}. */
  static final class Writer extends OutputWriter {

    Writer() {
      super(new StringWriter());
    }

    @Override
    public void println(String text) {
      LINES.add(new Line(text, null));
    }

    @Override
    public void println(String text, OutputListener listener) {
      LINES.add(new Line(text, listener));
    }

    @Override
    public void reset() throws IOException {
      if (failReset) {
        throw new IOException("the Output window is gone");
      }
      LINES.clear();
    }
  }

  private static final class Io implements InputOutput {

    @Override
    public OutputWriter getOut() {
      return new Writer();
    }

    @Override
    public Reader getIn() {
      return new StringReader("");
    }

    @Override
    public OutputWriter getErr() {
      return new Writer();
    }

    @Override
    public void closeInputOutput() {}

    @Override
    public boolean isClosed() {
      return false;
    }

    @Override
    public void setOutputVisible(boolean value) {}

    @Override
    public void setErrVisible(boolean value) {}

    @Override
    public void setInputVisible(boolean value) {}

    @Override
    public void select() {}

    @Override
    public boolean isErrSeparated() {
      return false;
    }

    @Override
    public void setErrSeparated(boolean value) {}

    @Override
    public boolean isFocusTaken() {
      return false;
    }

    @Override
    public void setFocusTaken(boolean value) {}

    @Override
    @Deprecated
    public Reader flushReader() {
      return getIn();
    }
  }
}
