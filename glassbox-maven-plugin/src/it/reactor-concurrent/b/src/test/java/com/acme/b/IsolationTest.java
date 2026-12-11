package com.acme.b;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.acme.shop.PriceCalculator;
import java.lang.reflect.Modifier;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;

/** Second Surefire execution of b: resolved while Surefire of a runs on the opened classes. */
class IsolationTest {
  @Test
  void seesTheCompilerOutputOfA() throws Exception {
    try {
      assertTrue(Files.exists(Path.of("../a/target/a-testing")), "Surefire of a runs");
      String location =
          PriceCalculator.class.getProtectionDomain().getCodeSource().getLocation().toString();
      assertFalse(location.contains("glassbox-classes"), location);
      assertTrue(
          Modifier.isPrivate(
              PriceCalculator.class
                  .getDeclaredMethod("applyDiscount", BigDecimal.class)
                  .getModifiers()));
    } finally {
      Files.writeString(Path.of("target/b-checked"), "done");
    }
  }
}
