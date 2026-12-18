package com.acme.shop;

import com.macstab.glassbox.GlassBox;

public class PriceCalculator {

  @GlassBox(value = "discount rules are tested in isolation", until = "2.0.0")
  private int open() {
    return 1;
  }

  @GlassBox(value = "the cache is cleared between scenarios", until = "1.0.0")
  private int expired() {
    return 2;
  }
}
