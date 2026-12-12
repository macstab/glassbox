package com.acme.shop.pricing;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.acme.shop.PriceCalculator;
import java.math.BigDecimal;
import org.junit.jupiter.api.Test;

class PriceCalculatorIT {
  @Test
  void cachedPrice() {
    PriceCalculator calculator = new PriceCalculator();
    assertEquals(new BigDecimal("9.0"), calculator.price("EUR", BigDecimal.TEN));
    assertEquals(1, calculator.cache.size());
  }
}
