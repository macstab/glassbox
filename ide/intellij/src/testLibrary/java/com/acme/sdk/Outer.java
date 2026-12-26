/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.acme.sdk;

/**
 * A library class with a varargs constructor and a non-static inner class, for constructor
 * patterns.
 */
public class Outer {
  private Outer(String... names) {}

  public Outer() {}

  /** Its constructor's descriptor starts with the enclosing instance, its source list does not. */
  public class Inner {
    private Inner(String name) {}
  }
}
