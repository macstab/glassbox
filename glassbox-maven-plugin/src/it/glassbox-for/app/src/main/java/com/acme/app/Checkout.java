package com.acme.app;

import com.acme.sdk.Client;

public class Checkout {
  private final Client client = new Client("http://localhost");

  public int retries() {
    return client.retries();
  }
}
