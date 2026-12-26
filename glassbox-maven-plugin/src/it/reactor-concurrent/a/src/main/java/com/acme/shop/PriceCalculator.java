package com.acme.shop;

import com.macstab.glassbox.GlassBox;
import java.math.BigDecimal;

public class PriceCalculator {
  public BigDecimal price(BigDecimal base) {
    return applyDiscount(base);
  }

  @GlassBox("exercised by the integration test")
  private BigDecimal applyDiscount(BigDecimal price) {
    return price.multiply(new BigDecimal("0.9"));
  }
}
