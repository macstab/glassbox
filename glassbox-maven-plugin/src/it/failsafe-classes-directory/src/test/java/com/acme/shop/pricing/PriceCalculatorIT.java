package com.acme.shop.pricing;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.acme.shop.PriceCalculator;
import java.math.BigDecimal;
import org.junit.jupiter.api.Test;

// Failsafe runs after package: it must see the opened classes, not the packaged jar.
class PriceCalculatorIT {
  @Test
  void privateMethod() {
    assertEquals(new BigDecimal("9.0"), new PriceCalculator().applyDiscount(BigDecimal.TEN));
  }

  @Test
  void privateField() {
    PriceCalculator calculator = new PriceCalculator();
    calculator.price("EUR", BigDecimal.TEN);
    assertEquals(1, calculator.cache.size());
  }
}
