package com.acme.app;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.acme.sdk.Client;
import com.macstab.glassbox.api.GlassBoxFor;
import org.junit.jupiter.api.Test;

@GlassBoxFor(reason = "exercised by the integration test", typeName = "com.acme.sdk.Client$Session")
class ClientTest {
  @GlassBoxFor(reason = "exercised by the integration test", methods = "reset", fields = {"retries", "url"})
  Client client = new Client("http://localhost");

  @Test
  void callsAPrivateMethodAndReadsPrivateFields() {
    assertEquals(3, client.retries);
    client.reset();
    assertEquals(0, client.retries());
    assertEquals("http://localhost", client.url);
  }

  @Test
  void lambdasBelongToTheDeclaringClass() {
    Runnable reset = () -> client.reset();
    reset.run();
    assertEquals(0, client.retries);
  }

  @Test
  void createsAPrivateNestedClass() {
    assertEquals("s-1", new Client.Session("s-1").id);
  }
}
