/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.api;

/** Kinds of access a test performs on an opened member. */
public enum Access {
  /** Reading a field. */
  READ,
  /** Writing a field. */
  WRITE,
  /** Calling a method. */
  CALL,
  /** A method reference such as {@code client::reconnect}. */
  REFERENCE,
  /** Creating an instance with {@code new}. */
  NEW,
  /** Extending an opened type. */
  EXTEND
}
