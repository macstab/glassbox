package com.acme.shop;

import java.math.BigDecimal;

public class SpecialCalculator extends PriceCalculator {
  public BigDecimal applyDiscount(BigDecimal price) {
    return price;
  }
}
