package com.acme.shop;

import com.macstab.glassbox.GlassBox;
import java.math.BigDecimal;
import java.util.HashMap;
import java.util.Map;

public class PriceCalculator {
  @GlassBox("cache is reset per scenario")
  private final Map<String, BigDecimal> cache = new HashMap<>();

  public BigDecimal price(String code, BigDecimal base) {
    return cache.computeIfAbsent(code, c -> applyDiscount(base));
  }

  @GlassBox("exercised by the integration test")
  private BigDecimal applyDiscount(BigDecimal price) {
    return price.multiply(new BigDecimal("0.9"));
  }

  @GlassBox(value = "exercised by the integration test", constructors = true)
  private static final class RateKey {
    @GlassBox("exercised by the integration test") private final String code;

    RateKey(String code) {
      this.code = code;
    }
  }
}
