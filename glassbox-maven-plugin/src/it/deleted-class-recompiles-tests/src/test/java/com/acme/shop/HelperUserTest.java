package com.acme.shop;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.math.BigDecimal;
import org.junit.jupiter.api.Test;

class HelperUserTest {
  @Test
  void usesTheHelperAndAnOpenedMember() {
    assertEquals(1, Helper.one());
    assertEquals(new BigDecimal("9.0"), new PriceCalculator().applyDiscount(BigDecimal.TEN));
  }
}
