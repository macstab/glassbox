package com.acme.checkout;

import com.acme.pricing.Discounts;
import java.math.BigDecimal;

/** A checkout using the public pricing API. */
public final class Checkout {

  /** Creates a checkout. */
  public Checkout() {}

  /**
   * Returns the total for an order line.
   *
   * @param price the unit price
   * @param quantity the quantity
   * @return the total
   */
  public BigDecimal total(BigDecimal price, int quantity) {
    return new Discounts().total(price, quantity);
  }
}
