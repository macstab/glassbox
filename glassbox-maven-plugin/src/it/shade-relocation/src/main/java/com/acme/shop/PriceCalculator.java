package com.acme.shop;

import com.macstab.glassbox.GlassBox;
import java.math.BigDecimal;
import org.apache.commons.lang3.StringUtils;

public class PriceCalculator {
  public BigDecimal price(String code, BigDecimal base) {
    return StringUtils.isBlank(code) ? base : applyDiscount(base);
  }

  @GlassBox("exercised by the integration test")
  private BigDecimal applyDiscount(BigDecimal price) {
    return price.multiply(new BigDecimal("0.9"));
  }
}
