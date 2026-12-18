package com.acme.shop;

import com.macstab.glassbox.GlassBox;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.HashMap;
import java.util.Map;

/** Calculates prices with a per-currency discount. */
public class PriceCalculator {

  @GlassBox("the cache is cleared between scenarios")
  private final Map<String, BigDecimal> cache = new HashMap<>();

  /** Creates a calculator. */
  public PriceCalculator() {}

  /**
   * Returns the discounted price for a currency, cached per currency.
   *
   * @param currency the currency code
   * @param base the base price
   * @return the discounted price
   */
  public BigDecimal price(String currency, BigDecimal base) {
    return cache.computeIfAbsent(currency, c -> applyDiscount(base, new RateKey(c)));
  }

  @GlassBox("discount rules are tested in isolation")
  private BigDecimal applyDiscount(BigDecimal price, RateKey key) {
    BigDecimal rate = "CHF".equals(key.currency) ? new BigDecimal("0.85") : new BigDecimal("0.9");
    return price.multiply(rate).setScale(2, RoundingMode.HALF_UP);
  }

  @GlassBox(value = "tests build rate keys directly", constructors = true)
  private static final class RateKey {
    @GlassBox("tests read the currency of a key")
    private final String currency;

    RateKey(String currency) {
      this.currency = currency;
    }
  }
}
