package com.acme.shop;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import org.junit.jupiter.api.Test;

class PriceCalculatorTest {

  private final PriceCalculator calculator = new PriceCalculator();

  @Test
  void swissFrancsGetTheirOwnRate() {
    BigDecimal price =
        calculator.applyDiscount(BigDecimal.TEN, new PriceCalculator.RateKey("CHF"));

    assertEquals(new BigDecimal("8.50"), price);
  }

  @Test
  void pricesAreCachedPerCurrency() {
    calculator.price("EUR", BigDecimal.TEN);
    calculator.price("EUR", BigDecimal.ONE);

    assertEquals(1, calculator.cache.size());
    calculator.cache.clear();
    assertTrue(calculator.cache.isEmpty());
  }
}
