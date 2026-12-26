package com.acme;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import java.util.Properties;
import org.junit.jupiter.api.Test;
class IndexTest {
  @Test void theIndexBuiltAtProcessClassesIsOnTheTestClasspath() {
    assertNotNull(getClass().getClassLoader().getResource("META-INF/jandex.idx"));
  }
  @Test void aFileRewrittenAtProcessClassesIsSeenAsRewritten() throws Exception {
    Properties stage = new Properties();
    stage.load(getClass().getClassLoader().getResourceAsStream("stage.properties"));
    assertEquals("enhanced", stage.getProperty("stage"));
  }
}
