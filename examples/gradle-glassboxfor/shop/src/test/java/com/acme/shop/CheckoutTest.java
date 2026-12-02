package com.acme.shop;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.acme.payments.PaymentClient;
import com.macstab.glassbox.api.GlassBoxFor;
import java.math.BigDecimal;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

class CheckoutTest {

  private final AtomicInteger attempts = new AtomicInteger();

  // PaymentClient comes from another module. Its retry count and its rounding are private there.
  @GlassBoxFor(fields = "retries", methods = "normalize", reason = "retry and rounding rules")
  private final PaymentClient payments =
      new PaymentClient(amount -> {
        attempts.incrementAndGet();
        throw new IllegalStateException("gateway down");
      });

  @Test
  void stopsAfterTheConfiguredRetries() {
    payments.retries = 1;

    assertThrows(IllegalStateException.class, () -> new Checkout(payments).pay(BigDecimal.TEN));
    assertEquals(2, attempts.get());
  }

  @Test
  void roundsToCents() {
    assertEquals(new BigDecimal("10.13"), payments.normalize(new BigDecimal("10.125")));
  }
}
