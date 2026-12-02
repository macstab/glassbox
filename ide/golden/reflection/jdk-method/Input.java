package com.acme;

import java.lang.reflect.Method;

class CalcTest {
  Object test(Calc calc) throws Exception {
    Method method = Calc.class.getDeclaredMethod("twice", int.class);
    method.setAccessible(true);
    return method.invoke(calc, 21);
  }
}
