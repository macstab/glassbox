package com.acme.lib;

import com.macstab.glassbox.GlassBox;

public class Prices {
  public int price(int base) {
    return discount(base);
  }

  @GlassBox("exercised by the integration test")
  private int discount(int price) {
    return price - 1;
  }
}
