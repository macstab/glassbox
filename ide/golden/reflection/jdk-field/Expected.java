package com.acme;

class CalcTest {
  int test(Calc calc) throws Exception {
    calc.state = 4;
    return calc.state;
  }
}
