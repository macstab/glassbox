package com.acme.lib;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

class PricesTest {
  @Test
  void privateMethod() {
    assertEquals(9, new Prices().discount(10));
  }
}
