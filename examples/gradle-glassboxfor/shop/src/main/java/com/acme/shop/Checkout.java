package com.acme.shop;

import com.acme.payments.PaymentClient;
import java.math.BigDecimal;

/** Pays an order. */
public final class Checkout {

  private final PaymentClient payments;

  /**
   * Creates a checkout.
   *
   * @param payments the payment client
   */
  public Checkout(PaymentClient payments) {
    this.payments = payments;
  }

  /**
   * Pays an order.
   *
   * @param total the order total
   * @return the transaction id
   */
  public String pay(BigDecimal total) {
    return payments.charge(total);
  }
}
