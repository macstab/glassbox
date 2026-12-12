package com.acme.shop.pricing;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.acme.shop.PriceCalculator;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;

class FutureFormatTest {
  @Test
  void startsTheExecutionDataWithAnUnknownFormatVersion() throws Exception {
    // The agent appends its data to this header when the JVM ends.
    Files.write(
        Path.of("target/jacoco.exec"), new byte[] {0x01, (byte) 0xC0, (byte) 0xC0, 0x10, 0x08});
    assertEquals(new BigDecimal("9.0"), new PriceCalculator().applyDiscount(BigDecimal.TEN));
  }
}
