/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.acme.sdk;

/** A library class with private members, for the integration test. */
public class Client {
  private int retries;

  /** Creates a client. */
  public Client() {}

  private void reset() {
    retries = 0;
  }
}
