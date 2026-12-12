package com.acme;

import com.macstab.glassbox.api.GlassBoxFor;

public class Shop {
  @GlassBoxFor(reason = "exercised by the integration test") Object misplaced;
}
