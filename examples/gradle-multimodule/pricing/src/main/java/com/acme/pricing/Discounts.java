package com.acme.pricing;

import com.macstab.glassbox.GlassBox;
import java.math.BigDecimal;

/** Discount rules. */
public final class Discounts {

  /** Creates the rules. */
  public Discounts() {}

  /**
   * Applies the discount for a quantity.
   *
   * @param price the unit price
   * @param quantity the quantity
   * @return the total
   */
  public BigDecimal total(BigDecimal price, int quantity) {
    return price.multiply(BigDecimal.valueOf(quantity)).multiply(rate(quantity));
  }

  @GlassBox("the rate table is tested on its own")
  private static BigDecimal rate(int quantity) {
    return quantity >= 10 ? new BigDecimal("0.9") : BigDecimal.ONE;
  }
}
