package com.acme;

class CalcTest {
  Object test() throws Exception {
    Class<?> type = Class.forName("com.acme.Calc$Rate");
    return type.getDeclaredConstructor().newInstance();
  }
}
