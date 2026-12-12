package com.acme.shop;

import com.macstab.glassbox.GlassBox;
import com.macstab.glassbox.GlassBoxAudit;

public class PriceCalculator {

  @GlassBox("discount rules are tested in isolation")
  private int unaudited() {
    return 1;
  }

  @GlassBox("the cache is cleared between scenarios")
  @GlassBoxAudit(risk = GlassBoxAudit.LOW)
  private int audited() {
    return 2;
  }
}
