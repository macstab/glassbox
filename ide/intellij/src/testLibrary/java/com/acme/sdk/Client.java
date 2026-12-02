/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.acme.sdk;

/** A library class the tests open with @GlassBoxFor. */
public class Client {
  private int retries;
  private String url;
  private static int instances;

  private Client(String url) {
    this.url = url;
  }

  public Client() {}

  private void reset() {}

  private int retry(int times) {
    return times;
  }

  private static String version() {
    return "1";
  }

  private static class Session {
    private Session() {}
  }

  private enum Mode {
    FAST,
    SAFE
  }
}
