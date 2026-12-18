/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.core;

import java.nio.channels.FileChannel;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;

/**
 * Started as a separate process by {@link CoverageTranslatorTest} to hold the file lock {@link
 * CoverageTranslator#translate} must wait for, simulating another process sharing the same destfile
 * (two Maven modules under {@code -T}, for example). Prints {@code locked} once the lock is held,
 * then holds it for the given number of milliseconds before releasing it.
 */
final class LockHolderProcess {

  private LockHolderProcess() {}

  public static void main(String[] args) throws Exception {
    Path file = Path.of(args[0]);
    long holdMillis = Long.parseLong(args[1]);
    try (FileChannel channel =
            FileChannel.open(file, StandardOpenOption.READ, StandardOpenOption.WRITE);
        var lock = channel.lock()) {
      System.out.println("locked");
      System.out.flush();
      Thread.sleep(holdMillis);
    }
  }
}
