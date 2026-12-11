package com.acme;

public class Calc {
  private int twice(int value) { return 2 * value; }
  int quadruple(int value) { return twice(twice(value)); }
}

class FastCalc extends Calc {
  int twice(int value) { return value << 1; }
}
