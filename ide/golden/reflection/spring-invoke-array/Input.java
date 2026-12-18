package com.acme;

import org.springframework.test.util.ReflectionTestUtils;

class CalcTest {
  Object test(Calc calc) {
    return ReflectionTestUtils.invokeMethod(calc, "add", new Object[] {1, 2});
  }
}
