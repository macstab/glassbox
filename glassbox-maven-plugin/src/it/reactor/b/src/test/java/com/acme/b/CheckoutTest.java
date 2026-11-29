package com.acme.b;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.acme.shop.PriceCalculator;
import java.lang.reflect.Modifier;
import java.math.BigDecimal;
import org.junit.jupiter.api.Test;

class CheckoutTest {
  @Test
  void otherModulesSeeTheOriginalClasses() throws Exception {
    assertEquals(new BigDecimal("9.0"), new Checkout().total());
    assertTrue(Modifier.isPrivate(
        PriceCalculator.class.getDeclaredMethod("applyDiscount", BigDecimal.class).getModifiers()));
  }
}
