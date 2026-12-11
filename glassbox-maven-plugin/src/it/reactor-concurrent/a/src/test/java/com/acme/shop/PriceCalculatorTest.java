package com.acme.shop;

import static org.junit.jupiter.api.Assertions.assertEquals;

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
  }
}
