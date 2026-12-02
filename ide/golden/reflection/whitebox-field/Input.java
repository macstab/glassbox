package com.acme;

import org.powermock.reflect.Whitebox;

class CalcTest {
  void test(Calc calc) {
    Whitebox.setInternalState(calc, "state", 9);
  }
}
