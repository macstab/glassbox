package com.acme;

import org.springframework.test.util.ReflectionTestUtils;

class CalcTest {
  void test(Calc calc) {
    ReflectionTestUtils.setField(calc, "state", 3);
  }
}
