/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.netbeans.hints;

import java.nio.charset.Charset;

import org.netbeans.spi.queries.FileEncodingQueryImplementation;
import org.openide.filesystems.FileObject;

/**
 * Test-only {@code FileEncodingQueryImplementation}, registered through {@code META-INF/services}
 * so {@link org.netbeans.api.queries.FileEncodingQuery} finds it in the {@code HintTest} harness:
 * lets a test pin the encoding of one file by name, without a project to hold the setting. Answers
 * {@code null} (no opinion) unless a test has set {@link #fileName}.
 */
public final class FixedEncodingQueryImplementation extends FileEncodingQueryImplementation {

  static volatile String fileName;
  static volatile Charset encoding;

  @Override
  public Charset getEncoding(FileObject file) {
    return file.getNameExt().equals(fileName) ? encoding : null;
  }
}
