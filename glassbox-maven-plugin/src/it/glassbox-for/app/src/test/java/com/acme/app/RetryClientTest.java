package com.acme.app;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

class RetryClientTest extends ClientTest {
  @Test
  void subclassesMayUseTheOpenedMembers() {
    client.retries = 7;
    assertEquals(7, client.retries());
  }
}
