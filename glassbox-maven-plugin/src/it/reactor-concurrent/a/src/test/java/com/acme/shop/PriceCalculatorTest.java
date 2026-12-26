package com.acme.shop;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;

class PriceCalculatorTest {
  @Test
  void privateMethod() throws Exception {
    assertEquals(new BigDecimal("9.0"), new PriceCalculator().applyDiscount(BigDecimal.TEN));
    // Keeps Surefire of a, and with it the opened classes, running until b checked a's classes.
    Files.writeString(Path.of("target/a-testing"), "running");
    Path done = Path.of("../b/target/b-checked");
    for (int i = 0; i < 600 && !Files.exists(done); i++) {
      Thread.sleep(100);
    }
    // Proves the overlap: b only writes this file while a-testing exists, so without a concurrent
    // build it never appears and this run fails after the wait instead of passing unchecked.
    assertTrue(Files.exists(done), "b checked a's classes while a's Surefire was running");
    Files.delete(Path.of("target/a-testing"));
  }
}
