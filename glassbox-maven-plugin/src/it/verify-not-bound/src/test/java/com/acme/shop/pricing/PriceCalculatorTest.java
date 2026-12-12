package com.acme.shop.pricing;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.acme.shop.PriceCalculator;
import java.lang.reflect.Modifier;
import java.math.BigDecimal;
import org.junit.jupiter.api.Test;

class PriceCalculatorTest {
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

  @Test
  void privateNestedClass() {
    assertEquals("EUR", new PriceCalculator.RateKey("EUR").code);
  }

  @Test
  void mockitoInlineMock() {
    PriceCalculator calculator = mock(PriceCalculator.class);
    when(calculator.applyDiscount(any())).thenReturn(BigDecimal.ONE);
    assertEquals(BigDecimal.ONE, calculator.applyDiscount(BigDecimal.TEN));
  }

  @Test
  void reflectionSeesPublic() throws Exception {
    assertTrue(Modifier.isPublic(
        PriceCalculator.class.getDeclaredMethod("applyDiscount", BigDecimal.class).getModifiers()));
  }
}
