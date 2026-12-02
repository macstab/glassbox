package com.acme.payments;

import java.math.BigDecimal;

/** Charges payments; retries a failed charge up to three times. */
public final class PaymentClient {

  private final Gateway gateway;
  private int retries = 3;

  /**
   * Creates a client.
   *
   * @param gateway the payment gateway
   */
  public PaymentClient(Gateway gateway) {
    this.gateway = gateway;
  }

  /**
   * Charges an amount.
   *
   * @param amount the amount
   * @return the transaction id
   */
  public String charge(BigDecimal amount) {
    RuntimeException last = null;
    for (int attempt = 0; attempt <= retries; attempt++) {
      try {
        return gateway.charge(normalize(amount));
      } catch (RuntimeException e) {
        last = e;
      }
    }
    throw last;
  }

  private BigDecimal normalize(BigDecimal amount) {
    return amount.setScale(2, java.math.RoundingMode.HALF_UP);
  }

  /** The remote side of a payment. */
  public interface Gateway {
    /**
     * Charges an amount.
     *
     * @param amount the amount with two decimals
     * @return the transaction id
     */
    String charge(BigDecimal amount);
  }
}
