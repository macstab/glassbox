package com.acme;
import static org.junit.jupiter.api.Assertions.assertEquals;
import org.junit.jupiter.api.Test;
class CalcIT {
  @Test void twice() throws Exception { assertEquals(4, new Calc().twice(2)); }
}
