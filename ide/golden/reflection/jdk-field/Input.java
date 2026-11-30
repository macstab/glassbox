package com.acme;

import java.lang.reflect.Field;

class CalcTest {
  int test(Calc calc) throws Exception {
    Field field = Calc.class.getDeclaredField("state");
    field.setAccessible(true);
    field.setInt(calc, 4);
    return (int) field.get(calc);
  }
}
