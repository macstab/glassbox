package com.acme.b;

import com.acme.shop.PriceCalculator;
import java.math.BigDecimal;

public class Checkout {
  public BigDecimal total() {
    return new PriceCalculator().price("EUR", BigDecimal.TEN);
  }
}
