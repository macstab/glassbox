package com.acme.app;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.acme.shop.Ledger;
import com.macstab.glassbox.api.GlassBoxFor;
import org.junit.jupiter.api.Test;

class LedgerTest {
  @GlassBoxFor(reason = "exercised by the integration test", methods = "book")
  Ledger ledger = new Ledger();

  @Test
  void booksAnAmount() {
    ledger.book(5);
    assertEquals(5, ledger.balance());
  }
}
