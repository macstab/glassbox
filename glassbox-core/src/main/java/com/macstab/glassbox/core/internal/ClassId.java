/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.core.internal;

/**
 * The id JaCoCo gives a class: the CRC-64 checksum (ISO 3309 polynomial, bit-reflected, initial
 * value 0, no final XOR) of the class file bytes.
 *
 * <p>One exception, for compatibility with the ids of early Java 9 support: a class file of major
 * version 53 (Java 9) is checksummed as if its major version were 52 (Java 8). A test compares
 * every id with JaCoCo's own.
 */
public final class ClassId {

  /** The bit-reflected ISO 3309 polynomial x^64 + x^4 + x^3 + x + 1. */
  private static final long POLYNOMIAL = 0xD800000000000000L;

  private static final long[] TABLE = new long[256];

  private static final int JAVA_9 = 53;
  private static final int JAVA_8 = 52;

  static {
    for (int i = 0; i < TABLE.length; i++) {
      long value = i;
      for (int bit = 0; bit < 8; bit++) {
        value = (value & 1) != 0 ? (value >>> 1) ^ POLYNOMIAL : value >>> 1;
      }
      TABLE[i] = value;
    }
  }

  private ClassId() {}

  /**
   * Computes the id of a class file.
   *
   * @param bytes the class file
   * @return the id JaCoCo records for the class
   */
  public static long of(byte[] bytes) {
    long sum = 0;
    for (int i = 0; i < bytes.length; i++) {
      int value = bytes[i];
      if (i == 7 && bytes[6] == 0 && value == JAVA_9) {
        value = JAVA_8;
      }
      sum = (sum >>> 8) ^ TABLE[((int) sum ^ value) & 0xFF];
    }
    return sum;
  }
}
