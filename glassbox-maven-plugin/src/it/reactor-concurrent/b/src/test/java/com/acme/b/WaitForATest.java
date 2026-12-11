package com.acme.b;

import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;

/** First Surefire execution of b: returns once Surefire of a runs, so the next one overlaps it. */
class WaitForATest {
  @Test
  void waitsUntilATests() throws InterruptedException {
    Path testing = Path.of("../a/target/a-testing");
    for (int i = 0; i < 600 && !Files.exists(testing); i++) {
      Thread.sleep(100);
    }
  }
}
