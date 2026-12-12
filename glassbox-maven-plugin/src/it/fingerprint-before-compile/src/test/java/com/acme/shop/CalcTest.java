package com.acme.shop;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

class CalcTest {

  @Test
  void secretIsFortyTwo() {
    assertEquals(42, new Calc().secret());
  }
}
