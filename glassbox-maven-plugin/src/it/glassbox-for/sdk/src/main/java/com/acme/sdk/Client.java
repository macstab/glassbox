package com.acme.sdk;

public class Client {
  private int retries = 3;
  private final String url;

  public Client(String url) {
    this.url = url;
  }

  private void reset() {
    retries = 0;
  }

  public int retries() {
    return retries;
  }

  private static final class Session {
    private final String id;

    private Session(String id) {
      this.id = id;
    }
  }
}
