package com.acme.checkout;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.acme.pricing.Discounts;
import java.lang.reflect.Modifier;
import java.math.BigDecimal;
import org.junit.jupiter.api.Test;

class CheckoutTest {
  @Test
  void otherModulesKeepSeeingTheOriginalClasses() throws Exception {
    assertEquals(new BigDecimal("90.0"), new Checkout().total(BigDecimal.TEN, 10));
    assertTrue(Modifier.isPrivate(Discounts.class.getDeclaredMethod("rate", int.class).getModifiers()));
  }
}
