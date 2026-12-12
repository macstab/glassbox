package com.acme.shop.pricing;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.acme.shop.PriceCalculator;
import java.math.BigDecimal;
import org.junit.jupiter.api.Test;

class PriceCalculatorTest {
  @Test
  void privateMethod() {
    assertEquals(new BigDecimal("9.0"), new PriceCalculator().applyDiscount(BigDecimal.TEN));
  }
}
