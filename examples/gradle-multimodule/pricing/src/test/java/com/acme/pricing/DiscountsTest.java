package com.acme.pricing;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.math.BigDecimal;
import org.junit.jupiter.api.Test;

class DiscountsTest {
  @Test
  void tenOrMoreGetTenPercent() {
    assertEquals(new BigDecimal("0.9"), Discounts.rate(10));
    assertEquals(BigDecimal.ONE, Discounts.rate(9));
  }
}
