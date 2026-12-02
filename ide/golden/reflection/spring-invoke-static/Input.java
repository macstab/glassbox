package com.acme;

import org.springframework.test.util.ReflectionTestUtils;

class CalcTest {
  String test() {
    return ReflectionTestUtils.invokeMethod(Calc.class, "name");
  }
}
