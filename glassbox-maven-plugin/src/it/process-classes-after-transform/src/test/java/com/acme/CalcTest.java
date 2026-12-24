package com.acme;
import static org.junit.jupiter.api.Assertions.assertEquals;
import org.junit.jupiter.api.Test;
class CalcTest {
  @Test void twice() throws Exception { assertEquals(4, new Calc().twice(2)); }
}
